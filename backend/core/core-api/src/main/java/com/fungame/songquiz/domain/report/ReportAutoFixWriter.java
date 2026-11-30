package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;
import com.fungame.songquiz.enums.ReportReason;
import com.fungame.songquiz.enums.ReportStatus;
import com.fungame.songquiz.storage.ReportAutoFixEntity;
import com.fungame.songquiz.storage.ReportAutoFixRepository;
import com.fungame.songquiz.storage.ReportEntity;
import com.fungame.songquiz.storage.ReportRepository;
import com.fungame.songquiz.storage.SongEntity;
import com.fungame.songquiz.storage.SongRepository;
import com.fungame.songquiz.support.error.CoreException;
import com.fungame.songquiz.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class ReportAutoFixWriter {

    static final Duration COOLDOWN = Duration.ofHours(24);
    static final Duration IN_PROGRESS_WINDOW = Duration.ofMinutes(5);
    static final long DAILY_YOUTUBE_LIMIT = 30;
    static final long DAILY_GEMINI_LIMIT = 30;

    private static final List<ReportAutoFixStatus> COOLDOWN_STATUSES =
            List.of(ReportAutoFixStatus.APPLIED, ReportAutoFixStatus.NO_ISSUE);
    private static final List<ReportAutoFixStatus> QUOTA_STATUSES = List.of(
            ReportAutoFixStatus.IN_PROGRESS,
            ReportAutoFixStatus.APPLIED,
            ReportAutoFixStatus.NO_ISSUE,
            ReportAutoFixStatus.FAILED);
    private static final List<ReportAutoFixStatus> PREVIOUS_VIDEO_STATUSES =
            List.of(ReportAutoFixStatus.APPLIED, ReportAutoFixStatus.ROLLED_BACK);

    private final ReportAutoFixRepository autoFixRepository;
    private final SongRepository songRepository;
    private final ReportRepository reportRepository;

    @Transactional
    public ReportAutoFixClaim claim(Report report, ReportAutoFixType fixType, LocalDateTime now) {
        Long songId = report.getContext().contentId();
        Optional<SongEntity> found = songRepository.findByIdForUpdate(songId);
        if (found.isEmpty()) {
            return ReportAutoFixClaim.skipped(recordSkippedInternal(
                    report.getId(), songId, fixType, null, "대상 곡을 찾을 수 없다", now));
        }

        SongEntity song = found.get();
        String beforeValue = beforeValueOf(song, fixType);

        if (autoFixRepository.existsBySongIdAndFixTypeAndStatusInAndCreatedAtAfter(
                songId, fixType, List.of(ReportAutoFixStatus.IN_PROGRESS), now.minus(IN_PROGRESS_WINDOW))) {
            return ReportAutoFixClaim.skipped(recordSkippedInternal(
                    report.getId(), songId, fixType, beforeValue, "같은 곡에 대한 자동 처리가 이미 진행 중이다", now));
        }

        if (autoFixRepository.existsBySongIdAndFixTypeAndStatusInAndCreatedAtAfter(
                songId, fixType, COOLDOWN_STATUSES, now.minus(COOLDOWN))) {
            return ReportAutoFixClaim.skipped(recordSkippedInternal(
                    report.getId(), songId, fixType, beforeValue, "최근 24시간 이내에 이미 자동 처리된 곡이다", now));
        }

        if (isDailyQuotaExceeded(fixType, now.toLocalDate().atStartOfDay())) {
            long limit = fixType == ReportAutoFixType.VIDEO ? DAILY_YOUTUBE_LIMIT : DAILY_GEMINI_LIMIT;
            return ReportAutoFixClaim.skipped(recordSkippedInternal(
                    report.getId(), songId, fixType, beforeValue, "일일 자동 처리 한도(" + limit + "건)를 초과했다", now));
        }

        ReportAutoFixEntity saved = autoFixRepository.save(ReportAutoFixEntity.inProgress(
                reportRepository.getReferenceById(report.getId()),
                songId, fixType, beforeValue, now));

        Set<String> excludedVideos = fixType == ReportAutoFixType.VIDEO
                ? new LinkedHashSet<>(autoFixRepository.findPreviousValues(
                        songId, ReportAutoFixType.VIDEO, PREVIOUS_VIDEO_STATUSES))
                : Set.of();

        return ReportAutoFixClaim.claimed(saved.getId(), toSongTarget(song), excludedVideos);
    }

    @Transactional
    public ReportAutoFixOutcome recordSkipped(Report report, ReportAutoFixType fixType, String reason,
                                              LocalDateTime now) {
        Long songId = report.getContext().contentId();
        return recordSkippedInternal(report.getId(), songId, fixType, null, reason, now);
    }

    @Transactional
    public ReportAutoFixOutcome applyVideoFix(Long autoFixId, Long reportId, Long songId,
                                              String newVideoLink, String reason) {
        ReportAutoFixEntity autoFix = findAutoFix(autoFixId);
        Optional<SongEntity> found = songRepository.findByIdForUpdate(songId);
        if (found.isEmpty()) {
            autoFix.markFailed("반영 시점에 대상 곡이 사라졌다");
            return toOutcome(autoFix);
        }
        if (songRepository.existsByVideoLinkAndIdNot(newVideoLink, songId)) {
            autoFix.markFailed("대체 영상 링크가 이미 다른 곡에 등록되어 있다");
            return toOutcome(autoFix);
        }

        found.get().changeVideoLink(newVideoLink);
        autoFix.apply(newVideoLink, reason);
        resolveOpenReports(reportId, songId, ReportReason.CONTENT_NOT_SHOWN);

        return toOutcome(autoFix);
    }

    @Transactional
    public ReportAutoFixOutcome applyHintFix(Long autoFixId, Long reportId, Long songId,
                                             String newHint, String reason) {
        ReportAutoFixEntity autoFix = findAutoFix(autoFixId);
        Optional<SongEntity> found = songRepository.findByIdForUpdate(songId);
        if (found.isEmpty()) {
            autoFix.markFailed("반영 시점에 대상 곡이 사라졌다");
            return toOutcome(autoFix);
        }

        found.get().changeHint(newHint);
        autoFix.apply(newHint, reason);
        resolveOpenReports(reportId, songId, ReportReason.HINT_WRONG);

        return toOutcome(autoFix);
    }

    @Transactional
    public ReportAutoFixOutcome applyAnswerFix(Long autoFixId, Long reportId, Long songId,
                                               List<String> newAnswers, String reason) {
        ReportAutoFixEntity autoFix = findAutoFix(autoFixId);
        Optional<SongEntity> found = songRepository.findByIdForUpdate(songId);
        if (found.isEmpty()) {
            autoFix.markFailed("반영 시점에 대상 곡이 사라졌다");
            return toOutcome(autoFix);
        }

        found.get().changeAnswers(newAnswers);
        autoFix.apply(String.join(",", newAnswers), reason);
        resolveOpenReports(reportId, songId, ReportReason.ANSWER_WRONG);

        return toOutcome(autoFix);
    }

    @Transactional
    public ReportAutoFixOutcome markNoIssueAndResolve(Long autoFixId, Long reportId, String reason) {
        ReportAutoFixEntity autoFix = findAutoFix(autoFixId);
        autoFix.markNoIssue(reason);
        reportRepository.findById(reportId)
                .ifPresent(report -> report.changeStatus(ReportStatus.RESOLVED));

        return toOutcome(autoFix);
    }

    @Transactional
    public ReportAutoFixOutcome markSkipped(Long autoFixId, String reason) {
        ReportAutoFixEntity autoFix = findAutoFix(autoFixId);
        autoFix.markSkipped(reason);

        return toOutcome(autoFix);
    }

    @Transactional
    public ReportAutoFixOutcome markFailed(Long autoFixId, String reason) {
        ReportAutoFixEntity autoFix = findAutoFix(autoFixId);
        autoFix.markFailed(reason);

        return toOutcome(autoFix);
    }

    @Transactional
    public void rollback(Long reportId, LocalDateTime now) {
        ReportAutoFixEntity autoFix = autoFixRepository.findTopByReportIdOrderByIdDesc(reportId)
                .orElseThrow(() -> new CoreException(ErrorType.AUTO_FIX_NOT_FOUND));

        if (autoFix.getStatus() != ReportAutoFixStatus.APPLIED) {
            throw new CoreException(ErrorType.AUTO_FIX_ROLLBACK_CONFLICT);
        }

        SongEntity song = songRepository.findByIdForUpdate(autoFix.getSongId())
                .orElseThrow(() -> new CoreException(ErrorType.AUTO_FIX_ROLLBACK_CONFLICT));

        restoreSongField(song, autoFix);
        autoFix.markRolledBack(now);
        autoFix.getReport().changeStatus(ReportStatus.OPEN);
    }

    private void restoreSongField(SongEntity song, ReportAutoFixEntity autoFix) {
        String beforeValue = autoFix.getBeforeValue();
        switch (autoFix.getFixType()) {
            case VIDEO -> {
                if (beforeValue == null || beforeValue.isBlank()
                        || songRepository.existsByVideoLinkAndIdNot(beforeValue, song.getId())) {
                    throw new CoreException(ErrorType.AUTO_FIX_ROLLBACK_CONFLICT);
                }
                song.changeVideoLink(beforeValue);
            }
            case HINT -> song.changeHint(beforeValue);
            case ANSWER -> song.changeAnswers(parseAnswers(beforeValue));
        }
    }

    private boolean isDailyQuotaExceeded(ReportAutoFixType fixType, LocalDateTime startOfToday) {
        if (fixType == ReportAutoFixType.VIDEO) {
            return autoFixRepository.countByFixTypeInAndStatusInAndCreatedAtGreaterThanEqual(
                    List.of(ReportAutoFixType.VIDEO), QUOTA_STATUSES, startOfToday) >= DAILY_YOUTUBE_LIMIT;
        }

        return autoFixRepository.countByFixTypeInAndStatusInAndCreatedAtGreaterThanEqual(
                List.of(ReportAutoFixType.HINT, ReportAutoFixType.ANSWER), QUOTA_STATUSES, startOfToday)
                >= DAILY_GEMINI_LIMIT;
    }

    private ReportAutoFixOutcome recordSkippedInternal(Long reportId, Long songId, ReportAutoFixType fixType,
                                                       String beforeValue, String reason, LocalDateTime now) {
        ReportAutoFixEntity saved = autoFixRepository.save(ReportAutoFixEntity.recorded(
                reportRepository.getReferenceById(reportId),
                songId, fixType, ReportAutoFixStatus.SKIPPED, beforeValue, reason, now));

        return toOutcome(saved);
    }

    private void resolveOpenReports(Long reportId, Long songId, ReportReason reason) {
        List<ReportEntity> openReports = reportRepository.findAllByContentIdAndReasonAndStatus(
                songId, reason, ReportStatus.OPEN);
        openReports.forEach(report -> report.changeStatus(ReportStatus.RESOLVED));

        reportRepository.findById(reportId)
                .ifPresent(report -> report.changeStatus(ReportStatus.RESOLVED));
    }

    private ReportAutoFixEntity findAutoFix(Long autoFixId) {
        return autoFixRepository.findById(autoFixId)
                .orElseThrow(() -> new CoreException(ErrorType.AUTO_FIX_NOT_FOUND));
    }

    private static String beforeValueOf(SongEntity song, ReportAutoFixType fixType) {
        return switch (fixType) {
            case VIDEO -> song.getVideoLink();
            case HINT -> song.getHint();
            case ANSWER -> song.getAnswers() == null ? "" : String.join(",", song.getAnswers());
        };
    }

    private static ReportAutoFixSongTarget toSongTarget(SongEntity song) {
        return new ReportAutoFixSongTarget(
                song.getId(),
                song.getTitle(),
                song.getSinger(),
                song.getVideoLink(),
                song.getHint(),
                song.getAnswers());
    }

    private static ReportAutoFixOutcome toOutcome(ReportAutoFixEntity entity) {
        return new ReportAutoFixOutcome(
                entity.getId(),
                entity.getFixType(),
                entity.getStatus(),
                entity.getBeforeValue(),
                entity.getAfterValue(),
                entity.getReason());
    }

    private static List<String> parseAnswers(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }

        return Arrays.stream(raw.split("\\s*,\\s*"))
                .filter(item -> !item.isBlank())
                .toList();
    }
}
