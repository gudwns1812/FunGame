package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.enums.ReportAutoFixType;
import com.fungame.songquiz.enums.ReportReason;

import java.util.ArrayList;
import java.util.List;

public record ReportSummary(
        String title,
        List<Line> lines
) {

    private static final String YOUTUBE_SHORT_URL = "https://youtu.be/";

    public record Line(
            String name,
            String value
    ) {
    }

    public static ReportSummary of(Report report) {
        return of(report, null);
    }

    public static ReportSummary of(Report report, ReportAutoFixOutcome outcome) {
        String baseTitle = titleOf(report.getReason());
        String title = outcome == null ? baseTitle : outcome.badge() + " " + baseTitle;

        return new ReportSummary(title, linesOf(report, outcome));
    }

    private static String titleOf(ReportReason reason) {
        return switch (reason) {
            case CONTENT_NOT_SHOWN -> "문제가 나오지 않는다";
            case CONTENT_WRONG -> "문제가 이상하다";
            case HINT_WRONG -> "힌트가 이상하다";
            case ANSWER_WRONG -> "답이 이상하다";
            case ETC -> "기타 문의";
        };
    }

    private static List<Line> linesOf(Report report, ReportAutoFixOutcome outcome) {
        ReportContext context = report.getContext();
        List<Line> lines = new ArrayList<>();

        addLine(lines, "신고 번호", report.getId());
        addLine(lines, "신고자", report.getMemberId());
        addLine(lines, "접수 위치", report.getSource());
        addLine(lines, "게임", context.gameType());
        addLine(lines, "카테고리", context.category());
        addLine(lines, "방", context.roomId());
        addLine(lines, "라운드", roundOf(context));
        addLine(lines, "문제 식별자", context.contentId());
        addLine(lines, "문제", context.content());
        addLine(lines, "정답", context.answer());
        addLine(lines, "힌트", context.hint());
        addLine(lines, "직접 작성", report.getDetail());

        if (outcome != null) {
            addLine(lines, "자동 처리", outcome.statusLabel());
            addLine(lines, "자동 수정 번호", outcome.autoFixId());
            addLine(lines, "변경 전", formatFixValue(outcome.fixType(), outcome.beforeValue()));
            addLine(lines, "변경 후", formatFixValue(outcome.fixType(), outcome.afterValue()));
            addLine(lines, "판단 사유", outcome.reason());
        }

        return List.copyOf(lines);
    }

    private static String formatFixValue(ReportAutoFixType fixType, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (fixType == ReportAutoFixType.VIDEO && !value.startsWith("http")) {
            return YOUTUBE_SHORT_URL + value;
        }

        return value;
    }

    private static String roundOf(ReportContext context) {
        if (context.currentRound() == null || context.totalRound() == null) {
            return null;
        }

        return context.currentRound() + " / " + context.totalRound();
    }

    private static void addLine(List<Line> lines, String name, Object value) {
        if (value == null || value.toString().isBlank()) {
            return;
        }

        lines.add(new Line(name, value.toString()));
    }
}
