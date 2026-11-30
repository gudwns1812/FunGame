package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.client.gemini.GeminiSongReview;
import com.fungame.songquiz.client.gemini.GeminiSongReviewRequest;
import com.fungame.songquiz.client.gemini.GeminiSongReviewer;
import com.fungame.songquiz.client.youtube.YoutubeDataClient;
import com.fungame.songquiz.client.youtube.YoutubeVideoStatus;
import com.fungame.songquiz.domain.quiz.SongAnswerNormalizer;
import com.fungame.songquiz.enums.GameType;
import com.fungame.songquiz.enums.ReportAutoFixType;
import com.fungame.songquiz.enums.ReportReason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportAutoFixService {

    private static final int SEARCH_MAX_RESULTS = 10;
    private static final long MIN_SONG_DURATION_SECONDS = 60;
    private static final long MAX_SONG_DURATION_SECONDS = 600;

    private final ReportAutoFixWriter autoFixWriter;
    private final ReportAutoFixReader autoFixReader;
    private final YoutubeDataClient youtubeDataClient;
    private final GeminiSongReviewer geminiSongReviewer;
    private final Clock clock;

    public Optional<ReportAutoFixOutcome> tryAutoFix(Report report) {
        Optional<ReportAutoFixType> fixType = targetTypeOf(report);
        if (fixType.isEmpty()) {
            return Optional.empty();
        }

        ReportAutoFixType type = fixType.get();
        LocalDateTime now = LocalDateTime.now(clock);

        if (!isClientConfigured(type)) {
            String message = type == ReportAutoFixType.VIDEO
                    ? "YouTube API 키가 설정되지 않았다"
                    : "Gemini API 키가 설정되지 않았다";
            return Optional.of(autoFixWriter.recordSkipped(report, type, message, now));
        }

        ReportAutoFixClaim claim = autoFixWriter.claim(report, type, now);
        if (!claim.claimed()) {
            return Optional.of(claim.skippedOutcome());
        }

        try {
            ReportAutoFixOutcome outcome = switch (type) {
                case VIDEO -> fixVideo(report, claim);
                case HINT -> fixHint(report, claim);
                case ANSWER -> fixAnswer(report, claim);
            };
            return Optional.of(outcome);
        } catch (Exception e) {
            log.warn("신고 자동 처리 중 예기치 않은 오류가 발생했다. reportId={}, fixType={}",
                    report.getId(), type, e);
            return Optional.of(autoFixWriter.markFailed(claim.autoFixId(), "자동 처리 중 오류가 발생했다"));
        }
    }

    public void rollback(Long reportId) {
        autoFixWriter.rollback(reportId, LocalDateTime.now(clock));
    }

    private ReportAutoFixOutcome fixVideo(Report report, ReportAutoFixClaim claim) {
        ReportAutoFixSongTarget song = claim.songTarget();
        String currentVideoLink = song.videoLink();

        Optional<Map<String, YoutubeVideoStatus>> currentStatuses =
                youtubeDataClient.fetchStatuses(List.of(currentVideoLink));
        if (currentStatuses.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), "YouTube API 영상 상태 조회에 실패했다");
        }

        YoutubeVideoStatus currentStatus = currentStatuses.get().get(currentVideoLink);
        if (currentStatus != null && currentStatus.isPlayableInKr()) {
            return autoFixWriter.markNoIssueAndResolve(
                    claim.autoFixId(), report.getId(), song.id(), "YouTube API 확인 결과 정상 재생 가능한 영상이다");
        }

        String brokenReason = currentStatus == null
                ? "삭제되었거나 비공개 영상"
                : currentStatus.unplayableReason();

        Optional<List<String>> searchedIds =
                youtubeDataClient.searchEmbeddableVideoIds(song.title(), song.singer(), SEARCH_MAX_RESULTS);
        if (searchedIds.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), brokenReason + " 확인했으나 대체 영상 검색에 실패했다");
        }

        Set<String> excluded = new HashSet<>(claim.excludedVideoIds());
        excluded.add(currentVideoLink);

        List<String> candidates = searchedIds.get().stream()
                .filter(id -> !excluded.contains(id))
                .filter(id -> !autoFixReader.isVideoLinkUsedByOtherSong(id, song.id()))
                .toList();
        if (candidates.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), brokenReason + " 확인했으나 대체 영상 후보가 없다");
        }

        Optional<Map<String, YoutubeVideoStatus>> candidateStatuses = youtubeDataClient.fetchStatuses(candidates);
        if (candidateStatuses.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), brokenReason + " 확인했으나 대체 영상 검증에 실패했다");
        }

        Map<String, YoutubeVideoStatus> statusMap = candidateStatuses.get();
        Optional<String> replacement = candidates.stream()
                .filter(id -> {
                    YoutubeVideoStatus status = statusMap.get(id);
                    return status != null
                            && status.isSuitableSongReplacement(MIN_SONG_DURATION_SECONDS, MAX_SONG_DURATION_SECONDS);
                })
                .findFirst();

        if (replacement.isEmpty()) {
            return autoFixWriter.markFailed(
                    claim.autoFixId(), brokenReason + " 확인했으나 재생 조건(임베드·KR·1~10분)을 만족하는 대체 영상이 없다");
        }

        return autoFixWriter.applyVideoFix(
                claim.autoFixId(), report.getId(), song.id(), replacement.get(),
                brokenReason + " 확인되어 대체 영상으로 교체했다");
    }

    private ReportAutoFixOutcome fixHint(Report report, ReportAutoFixClaim claim) {
        ReportAutoFixSongTarget song = claim.songTarget();
        Optional<GeminiSongReview> reviewed = geminiSongReviewer.review(new GeminiSongReviewRequest(
                song.title(), song.singer(), song.answers(), song.hint(), "HINT", report.getDetail()));
        if (reviewed.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), "Gemini 힌트 검토 호출에 실패했다");
        }

        GeminiSongReview review = reviewed.get();
        String reason = fallbackReason(review.reason(), "AI 힌트 검토 완료");
        if (!review.needsFix()) {
            return autoFixWriter.markSkipped(claim.autoFixId(), "AI 검토 결과 수정 불필요: " + reason);
        }

        Optional<String> normalized = SongAnswerNormalizer.normalizeHint(review.hint());
        if (normalized.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), "AI 가 제안한 힌트가 초성 규칙에 맞지 않는다: " + reason);
        }
        if (normalized.get().equals(song.hint())) {
            return autoFixWriter.markSkipped(claim.autoFixId(), "AI 제안 힌트가 기존 힌트와 같다: " + reason);
        }

        return autoFixWriter.applyHintFix(claim.autoFixId(), report.getId(), song.id(), normalized.get(), reason);
    }

    private ReportAutoFixOutcome fixAnswer(Report report, ReportAutoFixClaim claim) {
        ReportAutoFixSongTarget song = claim.songTarget();
        Optional<GeminiSongReview> reviewed = geminiSongReviewer.review(new GeminiSongReviewRequest(
                song.title(), song.singer(), song.answers(), song.hint(), "ANSWER", report.getDetail()));
        if (reviewed.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), "Gemini 정답 검토 호출에 실패했다");
        }

        GeminiSongReview review = reviewed.get();
        String reason = fallbackReason(review.reason(), "AI 정답 검토 완료");
        if (!review.needsFix()) {
            return autoFixWriter.markSkipped(claim.autoFixId(), "AI 검토 결과 수정 불필요: " + reason);
        }

        List<String> normalized = SongAnswerNormalizer.normalizeForStorage(song.title(), review.answers());
        if (normalized.isEmpty()) {
            return autoFixWriter.markFailed(claim.autoFixId(), "AI 가 제안한 정답이 규칙에 맞지 않는다: " + reason);
        }
        if (Set.copyOf(normalized).equals(Set.copyOf(song.answers()))) {
            return autoFixWriter.markSkipped(claim.autoFixId(), "AI 제안 정답이 기존 정답과 같다: " + reason);
        }

        return autoFixWriter.applyAnswerFix(claim.autoFixId(), report.getId(), song.id(), normalized, reason);
    }

    private boolean isClientConfigured(ReportAutoFixType type) {
        return type == ReportAutoFixType.VIDEO
                ? youtubeDataClient.isConfigured()
                : geminiSongReviewer.isConfigured();
    }

    public static boolean isEligible(Report report) {
        return targetTypeOf(report).isPresent();
    }

    private static Optional<ReportAutoFixType> targetTypeOf(Report report) {
        if (!report.pointsAtContent() || report.getContext().gameType() != GameType.SONG) {
            return Optional.empty();
        }

        return switch (report.getReason()) {
            case CONTENT_NOT_SHOWN -> Optional.of(ReportAutoFixType.VIDEO);
            case HINT_WRONG -> Optional.of(ReportAutoFixType.HINT);
            case ANSWER_WRONG -> Optional.of(ReportAutoFixType.ANSWER);
            case CONTENT_WRONG, ETC -> Optional.empty();
        };
    }

    private static String fallbackReason(String reason, String fallback) {
        return reason == null || reason.isBlank() ? fallback : reason.strip();
    }
}
