package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.client.gemini.GeminiSongReview;
import com.fungame.songquiz.client.gemini.GeminiSongReviewRequest;
import com.fungame.songquiz.client.gemini.GeminiSongReviewer;
import com.fungame.songquiz.client.youtube.YoutubeDataClient;
import com.fungame.songquiz.client.youtube.YoutubeVideoStatus;
import com.fungame.songquiz.enums.GameType;
import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;
import com.fungame.songquiz.enums.ReportReason;
import com.fungame.songquiz.enums.ReportSource;
import com.fungame.songquiz.enums.ReportStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReportAutoFixServiceTest {

    private static final Long REPORT_ID = 10L;
    private static final Long AUTO_FIX_ID = 50L;
    private static final Long SONG_ID = 777L;
    private static final String OLD_VIDEO = "oldVideo001";
    private static final String NEW_VIDEO = "newVideo002";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC);

    @Mock
    private ReportAutoFixWriter autoFixWriter;

    @Mock
    private ReportAutoFixReader autoFixReader;

    @Mock
    private YoutubeDataClient youtubeDataClient;

    @Mock
    private GeminiSongReviewer geminiSongReviewer;

    private ReportAutoFixService service;

    @BeforeEach
    void setUp() {
        service = new ReportAutoFixService(autoFixWriter, autoFixReader, youtubeDataClient, geminiSongReviewer, CLOCK);
    }

    @Test
    @DisplayName("SONG 이 아니거나 대상 외 신고 사유면 자동 처리를 시도하지 않는다.")
    void ignoresNonTargetReports() {
        assertThat(service.tryAutoFix(report(GameType.CS, ReportReason.CONTENT_NOT_SHOWN, SONG_ID, null))).isEmpty();
        assertThat(service.tryAutoFix(report(GameType.SONG, ReportReason.CONTENT_WRONG, SONG_ID, null))).isEmpty();
        assertThat(service.tryAutoFix(report(GameType.SONG, ReportReason.ETC, SONG_ID, "기타"))).isEmpty();
        assertThat(service.tryAutoFix(report(GameType.SONG, ReportReason.HINT_WRONG, null, null))).isEmpty();

        verify(autoFixWriter, never()).claim(any(), any(), any());
    }

    @Test
    @DisplayName("YouTube API 키가 없으면 호출을 건너뛰고 SKIPPED 를 반환한다.")
    void skipsVideoFixWhenYoutubeNotConfigured() {
        Report report = report(GameType.SONG, ReportReason.CONTENT_NOT_SHOWN, SONG_ID, null);
        given(youtubeDataClient.isConfigured()).willReturn(false);
        ReportAutoFixOutcome skipped = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.VIDEO, ReportAutoFixStatus.SKIPPED,
                null, null, "YouTube API 키가 설정되지 않았다");
        given(autoFixWriter.recordSkipped(eq(report), eq(ReportAutoFixType.VIDEO), any(), any())).willReturn(skipped);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(skipped);
        verify(autoFixWriter, never()).claim(any(), any(), any());
    }

    @Test
    @DisplayName("CONTENT_NOT_SHOWN 에서 현재 영상이 YouTube API 상 정상이면 교체하지 않고 NO_ISSUE 로 해결 처리한다.")
    void resolvesWithoutReplacementWhenVideoIsPlayable() {
        Report report = report(GameType.SONG, ReportReason.CONTENT_NOT_SHOWN, SONG_ID, null);
        given(youtubeDataClient.isConfigured()).willReturn(true);
        given(autoFixWriter.claim(eq(report), eq(ReportAutoFixType.VIDEO), any()))
                .willReturn(ReportAutoFixClaim.claimed(AUTO_FIX_ID, songTarget(), Set.of()));
        given(youtubeDataClient.fetchStatuses(List.of(OLD_VIDEO)))
                .willReturn(Optional.of(Map.of(OLD_VIDEO, playable(OLD_VIDEO, 210))));
        ReportAutoFixOutcome noIssue = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.VIDEO, ReportAutoFixStatus.NO_ISSUE,
                OLD_VIDEO, null, "YouTube API 확인 결과 정상 재생 가능한 영상이다");
        given(autoFixWriter.markNoIssueAndResolve(eq(AUTO_FIX_ID), eq(REPORT_ID), eq(SONG_ID), any()))
                .willReturn(noIssue);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(noIssue);
        verify(youtubeDataClient, never()).searchEmbeddableVideoIds(any(), any(), anyInt());
        verify(autoFixWriter, never()).applyVideoFix(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("현재 영상이 임베드 불가면 과거 이력과 중복 링크를 제외한 대체 영상으로 교체한다.")
    void replacesUnplayableVideoWithValidCandidate() {
        Report report = report(GameType.SONG, ReportReason.CONTENT_NOT_SHOWN, SONG_ID, null);
        given(youtubeDataClient.isConfigured()).willReturn(true);
        given(autoFixWriter.claim(eq(report), eq(ReportAutoFixType.VIDEO), any()))
                .willReturn(ReportAutoFixClaim.claimed(AUTO_FIX_ID, songTarget(), Set.of("prevBad0001")));
        given(youtubeDataClient.fetchStatuses(List.of(OLD_VIDEO)))
                .willReturn(Optional.of(Map.of(OLD_VIDEO, unembeddable(OLD_VIDEO))));
        given(youtubeDataClient.searchEmbeddableVideoIds("밤양갱", "비비", 10))
                .willReturn(Optional.of(List.of(OLD_VIDEO, "prevBad0001", "usedByOther", "tooShort001", NEW_VIDEO)));
        given(autoFixReader.isVideoLinkUsedByOtherSong("usedByOther", SONG_ID)).willReturn(true);
        given(autoFixReader.isVideoLinkUsedByOtherSong("tooShort001", SONG_ID)).willReturn(false);
        given(autoFixReader.isVideoLinkUsedByOtherSong(NEW_VIDEO, SONG_ID)).willReturn(false);
        given(youtubeDataClient.fetchStatuses(List.of("tooShort001", NEW_VIDEO)))
                .willReturn(Optional.of(Map.of(
                        "tooShort001", playable("tooShort001", 30),
                        NEW_VIDEO, playable(NEW_VIDEO, 200))));
        ReportAutoFixOutcome applied = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.VIDEO, ReportAutoFixStatus.APPLIED,
                OLD_VIDEO, NEW_VIDEO, "외부 임베드 차단 확인되어 대체 영상으로 교체했다");
        given(autoFixWriter.applyVideoFix(eq(AUTO_FIX_ID), eq(REPORT_ID), eq(SONG_ID), eq(NEW_VIDEO), any()))
                .willReturn(applied);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(applied);
        verify(autoFixWriter).applyVideoFix(eq(AUTO_FIX_ID), eq(REPORT_ID), eq(SONG_ID), eq(NEW_VIDEO), any());
    }

    @Test
    @DisplayName("현재 영상이 삭제됐지만 조건에 맞는 대체 영상이 없으면 FAILED 로 남긴다.")
    void marksFailedWhenNoSuitableReplacementFound() {
        Report report = report(GameType.SONG, ReportReason.CONTENT_NOT_SHOWN, SONG_ID, null);
        given(youtubeDataClient.isConfigured()).willReturn(true);
        given(autoFixWriter.claim(eq(report), eq(ReportAutoFixType.VIDEO), any()))
                .willReturn(ReportAutoFixClaim.claimed(AUTO_FIX_ID, songTarget(), Set.of()));
        given(youtubeDataClient.fetchStatuses(List.of(OLD_VIDEO)))
                .willReturn(Optional.of(Map.of()));
        given(youtubeDataClient.searchEmbeddableVideoIds("밤양갱", "비비", 10))
                .willReturn(Optional.of(List.of(OLD_VIDEO)));
        ReportAutoFixOutcome failed = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.VIDEO, ReportAutoFixStatus.FAILED,
                OLD_VIDEO, null, "삭제되었거나 비공개 영상 확인했으나 대체 영상 후보가 없다");
        given(autoFixWriter.markFailed(eq(AUTO_FIX_ID), any())).willReturn(failed);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(failed);
        verify(autoFixWriter, never()).applyVideoFix(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("HINT_WRONG 에서 Gemini 가 수정 필요로 판단하고 유효한 초성이면 힌트를 교체한다.")
    void appliesValidHintFix() {
        Report report = report(GameType.SONG, ReportReason.HINT_WRONG, SONG_ID, "초성이 틀려요");
        given(geminiSongReviewer.isConfigured()).willReturn(true);
        given(autoFixWriter.claim(eq(report), eq(ReportAutoFixType.HINT), any()))
                .willReturn(ReportAutoFixClaim.claimed(AUTO_FIX_ID, songTarget(), Set.of()));
        given(geminiSongReviewer.review(any(GeminiSongReviewRequest.class)))
                .willReturn(Optional.of(new GeminiSongReview(true, "밤양갱의 초성은 ㅂㅇㄱ이다.", "ㅂ ㅇ ㄱ", List.of())));
        ReportAutoFixOutcome applied = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.HINT, ReportAutoFixStatus.APPLIED,
                "ㅂㅇㅋ", "ㅂㅇㄱ", "밤양갱의 초성은 ㅂㅇㄱ이다.");
        given(autoFixWriter.applyHintFix(AUTO_FIX_ID, REPORT_ID, SONG_ID, "ㅂㅇㄱ", "밤양갱의 초성은 ㅂㅇㄱ이다."))
                .willReturn(applied);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(applied);
    }

    @Test
    @DisplayName("HINT_WRONG 에서 Gemini 가 수정 불필요로 판단하면 SKIPPED 로 남기고 DB 를 바꾸지 않는다.")
    void skipsHintWhenGeminiSaysNoFixNeeded() {
        Report report = report(GameType.SONG, ReportReason.HINT_WRONG, SONG_ID, null);
        given(geminiSongReviewer.isConfigured()).willReturn(true);
        given(autoFixWriter.claim(eq(report), eq(ReportAutoFixType.HINT), any()))
                .willReturn(ReportAutoFixClaim.claimed(AUTO_FIX_ID, songTarget(), Set.of()));
        given(geminiSongReviewer.review(any()))
                .willReturn(Optional.of(new GeminiSongReview(false, "현재 초성이 맞다.", "ㅂㅇㅋ", List.of())));
        ReportAutoFixOutcome skipped = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.HINT, ReportAutoFixStatus.SKIPPED,
                "ㅂㅇㅋ", null, "AI 검토 결과 수정 불필요: 현재 초성이 맞다.");
        given(autoFixWriter.markSkipped(eq(AUTO_FIX_ID), any())).willReturn(skipped);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(skipped);
        verify(autoFixWriter, never()).applyHintFix(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("ANSWER_WRONG 에서 Gemini 제안을 정규화하고 원본 제목을 보존해 반영한다.")
    void appliesNormalizedAnswerFix() {
        Report report = report(GameType.SONG, ReportReason.ANSWER_WRONG, SONG_ID, "한글 독음이 안 먹혀요");
        ReportAutoFixSongTarget target = new ReportAutoFixSongTarget(
                SONG_ID, "Whiplash", "aespa", OLD_VIDEO, "ㅇㅍㄹㅅ", List.of("Whiplash", "whiplash"));
        given(geminiSongReviewer.isConfigured()).willReturn(true);
        given(autoFixWriter.claim(eq(report), eq(ReportAutoFixType.ANSWER), any()))
                .willReturn(ReportAutoFixClaim.claimed(AUTO_FIX_ID, target, Set.of()));
        given(geminiSongReviewer.review(any()))
                .willReturn(Optional.of(new GeminiSongReview(
                        true, "한글 독음 별칭을 추가한다.", "", List.of("위플래시", "위플래쉬"))));
        List<String> expectedAnswers = List.of("Whiplash", "whiplash", "위플래시", "위플래쉬");
        ReportAutoFixOutcome applied = new ReportAutoFixOutcome(
                AUTO_FIX_ID, ReportAutoFixType.ANSWER, ReportAutoFixStatus.APPLIED,
                "Whiplash,whiplash", "Whiplash,whiplash,위플래시,위플래쉬", "한글 독음 별칭을 추가한다.");
        given(autoFixWriter.applyAnswerFix(AUTO_FIX_ID, REPORT_ID, SONG_ID, expectedAnswers, "한글 독음 별칭을 추가한다."))
                .willReturn(applied);

        Optional<ReportAutoFixOutcome> result = service.tryAutoFix(report);

        assertThat(result).contains(applied);
    }

    @Test
    @DisplayName("롤백은 현재 시각과 함께 Writer 에 위임한다.")
    void delegatesRollback() {
        service.rollback(REPORT_ID);

        verify(autoFixWriter).rollback(REPORT_ID, LocalDateTime.of(2026, 11, 29, 12, 0));
    }

    private static ReportAutoFixSongTarget songTarget() {
        return new ReportAutoFixSongTarget(SONG_ID, "밤양갱", "비비", OLD_VIDEO, "ㅂㅇㅋ", List.of("밤양갱"));
    }

    private static YoutubeVideoStatus playable(String id, long seconds) {
        return new YoutubeVideoStatus(id, true, true, false, false, seconds);
    }

    private static YoutubeVideoStatus unembeddable(String id) {
        return new YoutubeVideoStatus(id, true, false, false, false, 200);
    }

    private static Report report(GameType gameType, ReportReason reason, Long contentId, String detail) {
        return Report.restore(REPORT_ID, 1L, "신고자", ReportSource.IN_GAME, reason, detail,
                new ReportContext(gameType, "KPOP", contentId, 42L, 1, 5, OLD_VIDEO, "비비 - 밤양갱", "비비 - ㅂㅇㅋ"),
                ReportStatus.OPEN, LocalDateTime.of(2026, 11, 29, 12, 0), List.of());
    }
}
