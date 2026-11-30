package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.enums.Category;
import com.fungame.songquiz.enums.GameType;
import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;
import com.fungame.songquiz.enums.ReportReason;
import com.fungame.songquiz.enums.ReportSource;
import com.fungame.songquiz.enums.ReportStatus;
import com.fungame.songquiz.storage.MemberEntity;
import com.fungame.songquiz.storage.ReportAutoFixEntity;
import com.fungame.songquiz.storage.ReportAutoFixRepository;
import com.fungame.songquiz.storage.ReportEntity;
import com.fungame.songquiz.storage.ReportRepository;
import com.fungame.songquiz.storage.SongEntity;
import com.fungame.songquiz.storage.SongRepository;
import com.fungame.songquiz.support.error.CoreException;
import com.fungame.songquiz.support.error.ErrorType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class ReportAutoFixWriterTest {

    private static final Long REPORT_ID = 10L;
    private static final Long SONG_ID = 777L;
    private static final Long AUTO_FIX_ID = 55L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 15, 0);

    @Mock
    private ReportAutoFixRepository autoFixRepository;

    @Mock
    private SongRepository songRepository;

    @Mock
    private ReportRepository reportRepository;

    private ReportAutoFixWriter writer;

    @BeforeEach
    void setUp() {
        writer = new ReportAutoFixWriter(autoFixRepository, songRepository, reportRepository);
    }

    @Test
    @DisplayName("같은 곡에 최근 24시간 이내 처리 이력이 있으면 쿨다운으로 SKIPPED 처리한다.")
    void skipsDuringCooldown() {
        SongEntity song = songEntity("oldVideo001", "ㅂㅇㄱ", List.of("밤양갱"));
        given(songRepository.findByIdForUpdate(SONG_ID)).willReturn(Optional.of(song));
        given(autoFixRepository.existsBySongIdAndFixTypeAndStatusInAndCreatedAtAfter(
                eq(SONG_ID), eq(ReportAutoFixType.VIDEO), eq(List.of(ReportAutoFixStatus.IN_PROGRESS)), any()))
                .willReturn(false);
        given(autoFixRepository.existsBySongIdAndFixTypeAndStatusInAndCreatedAtAfter(
                eq(SONG_ID), eq(ReportAutoFixType.VIDEO),
                eq(List.of(ReportAutoFixStatus.APPLIED, ReportAutoFixStatus.NO_ISSUE)), any()))
                .willReturn(true);
        given(reportRepository.getReferenceById(REPORT_ID)).willReturn(reportEntity(ReportReason.CONTENT_NOT_SHOWN));
        given(autoFixRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));

        ReportAutoFixClaim claim = writer.claim(report(ReportReason.CONTENT_NOT_SHOWN), ReportAutoFixType.VIDEO, NOW);

        assertThat(claim.claimed()).isFalse();
        assertThat(claim.skippedOutcome().status()).isEqualTo(ReportAutoFixStatus.SKIPPED);
        assertThat(claim.skippedOutcome().reason()).contains("24시간");
    }

    @Test
    @DisplayName("일일 한도(30건)에 도달하면 SKIPPED 처리한다.")
    void skipsWhenDailyQuotaExceeded() {
        SongEntity song = songEntity("oldVideo001", "ㅂㅇㄱ", List.of("밤양갱"));
        given(songRepository.findByIdForUpdate(SONG_ID)).willReturn(Optional.of(song));
        given(autoFixRepository.existsBySongIdAndFixTypeAndStatusInAndCreatedAtAfter(any(), any(), any(), any()))
                .willReturn(false);
        given(autoFixRepository.countByFixTypeInAndStatusInAndCreatedAtGreaterThanEqual(
                eq(List.of(ReportAutoFixType.VIDEO)), any(), eq(NOW.toLocalDate().atStartOfDay())))
                .willReturn(ReportAutoFixWriter.DAILY_YOUTUBE_LIMIT);
        given(reportRepository.getReferenceById(REPORT_ID)).willReturn(reportEntity(ReportReason.CONTENT_NOT_SHOWN));
        given(autoFixRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));

        ReportAutoFixClaim claim = writer.claim(report(ReportReason.CONTENT_NOT_SHOWN), ReportAutoFixType.VIDEO, NOW);

        assertThat(claim.claimed()).isFalse();
        assertThat(claim.skippedOutcome().reason()).contains("일일 자동 처리 한도");
    }

    @Test
    @DisplayName("영상 교체 적용 시 곡 링크를 바꾸고 같은 곡 · 같은 사유의 OPEN 신고들을 모두 RESOLVED 로 바꾼다.")
    void appliesVideoFixAndResolvesOpenReports() {
        ReportEntity openReport1 = reportEntity(ReportReason.CONTENT_NOT_SHOWN);
        ReportEntity openReport2 = reportEntity(ReportReason.CONTENT_NOT_SHOWN);
        ReportAutoFixEntity autoFix = ReportAutoFixEntity.inProgress(
                openReport1, SONG_ID, ReportAutoFixType.VIDEO, "oldVideo001", NOW);
        SongEntity song = songEntity("oldVideo001", "ㅂㅇㄱ", List.of("밤양갱"));

        given(autoFixRepository.findById(AUTO_FIX_ID)).willReturn(Optional.of(autoFix));
        given(songRepository.findByIdForUpdate(SONG_ID)).willReturn(Optional.of(song));
        given(songRepository.existsByVideoLinkAndIdNot("newVideo002", SONG_ID)).willReturn(false);
        given(reportRepository.findAllByContentIdAndReasonAndStatus(
                SONG_ID, ReportReason.CONTENT_NOT_SHOWN, ReportStatus.OPEN))
                .willReturn(List.of(openReport1, openReport2));
        given(reportRepository.findById(REPORT_ID)).willReturn(Optional.of(openReport1));

        ReportAutoFixOutcome outcome = writer.applyVideoFix(
                AUTO_FIX_ID, REPORT_ID, SONG_ID, "newVideo002", "임베드 차단 확인되어 교체");

        assertThat(song.getVideoLink()).isEqualTo("newVideo002");
        assertThat(outcome.status()).isEqualTo(ReportAutoFixStatus.APPLIED);
        assertThat(openReport1.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        assertThat(openReport2.getStatus()).isEqualTo(ReportStatus.RESOLVED);
    }

    @Test
    @DisplayName("정상 영상 확인(NO_ISSUE) 시 곡을 수정하지 않고 같은 곡 · 사유의 OPEN 신고들을 RESOLVED 로 바꾼다.")
    void marksNoIssueAndResolvesReport() {
        ReportEntity reportEntity = reportEntity(ReportReason.CONTENT_NOT_SHOWN);
        ReportAutoFixEntity autoFix = ReportAutoFixEntity.inProgress(
                reportEntity, SONG_ID, ReportAutoFixType.VIDEO, "oldVideo001", NOW);
        given(autoFixRepository.findById(AUTO_FIX_ID)).willReturn(Optional.of(autoFix));
        given(reportRepository.findAllByContentIdAndReasonAndStatus(
                SONG_ID, ReportReason.CONTENT_NOT_SHOWN, ReportStatus.OPEN))
                .willReturn(List.of(reportEntity));
        given(reportRepository.findById(REPORT_ID)).willReturn(Optional.of(reportEntity));

        ReportAutoFixOutcome outcome = writer.markNoIssueAndResolve(AUTO_FIX_ID, REPORT_ID, SONG_ID, "정상 영상");

        assertThat(outcome.status()).isEqualTo(ReportAutoFixStatus.NO_ISSUE);
        assertThat(reportEntity.getStatus()).isEqualTo(ReportStatus.RESOLVED);
    }

    @Test
    @DisplayName("롤백 시 수정 전 값으로 곡을 복원하고 이력을 ROLLED_BACK, 신고를 OPEN 으로 되돌린다.")
    void rollsBackAppliedVideoFix() {
        ReportEntity reportEntity = reportEntity(ReportReason.CONTENT_NOT_SHOWN);
        reportEntity.changeStatus(ReportStatus.RESOLVED);
        ReportAutoFixEntity autoFix = ReportAutoFixEntity.inProgress(
                reportEntity, SONG_ID, ReportAutoFixType.VIDEO, "oldVideo001", NOW);
        autoFix.apply("newVideo002", "교체");
        SongEntity song = songEntity("newVideo002", "ㅂㅇㄱ", List.of("밤양갱"));

        given(autoFixRepository.findTopByReportIdOrderByIdDesc(REPORT_ID)).willReturn(Optional.of(autoFix));
        given(songRepository.findByIdForUpdate(SONG_ID)).willReturn(Optional.of(song));
        given(songRepository.existsByVideoLinkAndIdNot("oldVideo001", song.getId())).willReturn(false);

        writer.rollback(REPORT_ID, NOW.plusHours(1));

        assertThat(song.getVideoLink()).isEqualTo("oldVideo001");
        assertThat(autoFix.getStatus()).isEqualTo(ReportAutoFixStatus.ROLLED_BACK);
        assertThat(autoFix.getRolledBackAt()).isEqualTo(NOW.plusHours(1));
        assertThat(reportEntity.getStatus()).isEqualTo(ReportStatus.OPEN);
    }

    @Test
    @DisplayName("이력이 없으면 AUTO_FIX_NOT_FOUND(R006), APPLIED 가 아니면 AUTO_FIX_ROLLBACK_CONFLICT(R007) 를 던진다.")
    void rejectsInvalidRollback() {
        given(autoFixRepository.findTopByReportIdOrderByIdDesc(REPORT_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> writer.rollback(REPORT_ID, NOW))
                .isInstanceOf(CoreException.class)
                .hasFieldOrPropertyWithValue("type", ErrorType.AUTO_FIX_NOT_FOUND);

        ReportAutoFixEntity skipped = ReportAutoFixEntity.recorded(
                reportEntity(ReportReason.HINT_WRONG), SONG_ID, ReportAutoFixType.HINT,
                ReportAutoFixStatus.SKIPPED, "ㅂㅇㄱ", "수정 불필요", NOW);
        given(autoFixRepository.findTopByReportIdOrderByIdDesc(REPORT_ID)).willReturn(Optional.of(skipped));

        assertThatThrownBy(() -> writer.rollback(REPORT_ID, NOW))
                .isInstanceOf(CoreException.class)
                .hasFieldOrPropertyWithValue("type", ErrorType.AUTO_FIX_ROLLBACK_CONFLICT);
    }

    private static SongEntity songEntity(String videoLink, String hint, List<String> answers) {
        return SongEntity.open(new SongEntity.Quiz(
                "밤양갱", "비비", List.of(Category.KPOP), LocalDate.of(2024, 2, 13), 0, answers, hint), videoLink);
    }

    private static ReportEntity reportEntity(ReportReason reason) {
        return ReportEntity.open(
                mock(MemberEntity.class),
                ReportSource.IN_GAME,
                reason,
                null,
                new ReportEntity.GameContext(
                        GameType.SONG, "KPOP", SONG_ID, 42L, 1, 5, "oldVideo001", "비비 - 밤양갱", "비비 - ㅂㅇㄱ"));
    }

    private static Report report(ReportReason reason) {
        return Report.restore(REPORT_ID, 1L, "신고자", ReportSource.IN_GAME, reason, null,
                new ReportContext(GameType.SONG, "KPOP", SONG_ID, 42L, 1, 5, "oldVideo001", "비비 - 밤양갱", "비비 - ㅂㅇㄱ"),
                ReportStatus.OPEN, NOW, List.of());
    }
}
