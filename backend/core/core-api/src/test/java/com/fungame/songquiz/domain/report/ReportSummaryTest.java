package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.enums.GameType;
import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;
import com.fungame.songquiz.enums.ReportReason;
import com.fungame.songquiz.enums.ReportSource;
import com.fungame.songquiz.enums.ReportStatus;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReportSummaryTest {

    private static final Long MEMBER_ID = 3L;
    private static final Long ROOM_ID = 42L;
    private static final Long CONTENT_ID = 777L;

    private static Report roundRunningReport() {
        return Report.open(MEMBER_ID, ReportSource.IN_GAME, ReportReason.HINT_WRONG, null,
                new ReportContext(GameType.SONG, "KPOP", CONTENT_ID, ROOM_ID, 2, 5,
                        "https://youtu.be/BzYnNdJhZQw", "아이유 - 밤편지", "아이유 - ㅂㅍㅈ"));
    }

    private static Report lobbyReport() {
        return Report.open(MEMBER_ID, ReportSource.LOBBY, ReportReason.ETC, "로그인하면 가끔 튕겨요",
                ReportContext.outsideGame(null, null));
    }

    private static Report sampleReport(ReportReason reason) {
        return Report.restore(10L, 1L, "신고자", ReportSource.IN_GAME, reason, null,
                new ReportContext(GameType.SONG, "KPOP", CONTENT_ID, ROOM_ID, 1, 5,
                        "oldVideo001", "비비 - 밤양갱", "비비 - ㅂㅇㄱ"),
                ReportStatus.OPEN, LocalDateTime.of(2026, 11, 29, 12, 0), List.of());
    }

    @Test
    @DisplayName("사유가 제목이 된다.")
    void makesReasonTheTitle() {
        assertThat(ReportSummary.of(roundRunningReport()).title()).contains("힌트");
    }

    @Test
    @DisplayName("라운드 진행 중 신고는 문제와 정답, 힌트까지 담는다.")
    void carriesWholeContextWhileRoundRunning() {
        ReportSummary summary = ReportSummary.of(roundRunningReport());

        assertThat(summary.lines())
                .extracting(ReportSummary.Line::value)
                .contains(String.valueOf(CONTENT_ID),
                        String.valueOf(ROOM_ID),
                        "2 / 5",
                        "https://youtu.be/BzYnNdJhZQw",
                        "아이유 - 밤편지",
                        "아이유 - ㅂㅍㅈ");
    }

    @Test
    @DisplayName("없는 값은 줄로 만들지 않는다.")
    void skipsMissingValues() {
        ReportSummary summary = ReportSummary.of(lobbyReport());

        assertThat(summary.lines())
                .extracting(ReportSummary.Line::value)
                .doesNotContainNull();
        assertThat(summary.lines())
                .extracting(ReportSummary.Line::name)
                .doesNotContain("문제", "정답", "힌트", "방");
    }

    @Test
    @DisplayName("직접 작성한 내용은 그대로 담는다.")
    void carriesWrittenDetail() {
        ReportSummary summary = ReportSummary.of(lobbyReport());

        assertThat(summary.lines())
                .extracting(ReportSummary.Line::value)
                .contains("로그인하면 가끔 튕겨요");
    }

    @Test
    @DisplayName("누가 신고했는지 담는다.")
    void carriesReporter() {
        ReportSummary summary = ReportSummary.of(lobbyReport());

        assertThat(summary.lines())
                .extracting(ReportSummary.Line::value)
                .contains(String.valueOf(MEMBER_ID));
    }

    @Test
    @DisplayName("자동 해결된 영상 교체 결과는 제목에 [자동 해결] 과 변경 전후 유튜브 링크를 싣는다.")
    void formatsAppliedVideoOutcome() {
        Report report = sampleReport(ReportReason.CONTENT_NOT_SHOWN);
        ReportAutoFixOutcome outcome = new ReportAutoFixOutcome(
                50L, ReportAutoFixType.VIDEO, ReportAutoFixStatus.APPLIED,
                "oldVideo001", "newVideo002", "외부 임베드 차단 확인되어 대체 영상으로 교체했다");

        ReportSummary summary = ReportSummary.of(report, outcome);

        assertThat(summary.title()).isEqualTo("[자동 해결] 문제가 나오지 않는다");
        assertThat(summary.lines())
                .extracting(ReportSummary.Line::name, ReportSummary.Line::value)
                .contains(
                        Tuple.tuple("자동 처리", "적용 완료"),
                        Tuple.tuple("자동 수정 번호", "50"),
                        Tuple.tuple("변경 전", "https://youtu.be/oldVideo001"),
                        Tuple.tuple("변경 후", "https://youtu.be/newVideo002"),
                        Tuple.tuple("판단 사유", "외부 임베드 차단 확인되어 대체 영상으로 교체했다"));
    }

    @Test
    @DisplayName("정상 판별된 영상 신고는 [자동 확인] 으로 표시한다.")
    void formatsNoIssueOutcome() {
        Report report = sampleReport(ReportReason.CONTENT_NOT_SHOWN);
        ReportAutoFixOutcome outcome = new ReportAutoFixOutcome(
                51L, ReportAutoFixType.VIDEO, ReportAutoFixStatus.NO_ISSUE,
                "oldVideo001", null, "YouTube API 확인 결과 정상 재생 가능한 영상이다");

        ReportSummary summary = ReportSummary.of(report, outcome);

        assertThat(summary.title()).isEqualTo("[자동 확인] 문제가 나오지 않는다");
        assertThat(summary.lines())
                .extracting(ReportSummary.Line::name)
                .doesNotContain("변경 후");
    }

    @Test
    @DisplayName("실패 · 건너뜀 결과는 [수동 확인 필요] 로 표시한다.")
    void formatsManualCheckOutcome() {
        Report report = sampleReport(ReportReason.HINT_WRONG);
        ReportAutoFixOutcome outcome = new ReportAutoFixOutcome(
                52L, ReportAutoFixType.HINT, ReportAutoFixStatus.SKIPPED,
                "ㅂㅇㄱ", null, "AI 검토 결과 수정 불필요: 현재 초성이 맞다.");

        ReportSummary summary = ReportSummary.of(report, outcome);

        assertThat(summary.title()).isEqualTo("[수동 확인 필요] 힌트가 이상하다");
    }
}
