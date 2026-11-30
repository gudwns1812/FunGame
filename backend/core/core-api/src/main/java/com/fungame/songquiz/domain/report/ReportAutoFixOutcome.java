package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;

public record ReportAutoFixOutcome(
        Long autoFixId,
        ReportAutoFixType fixType,
        ReportAutoFixStatus status,
        String beforeValue,
        String afterValue,
        String reason
) {

    public String badge() {
        return switch (status) {
            case APPLIED -> "[자동 해결]";
            case NO_ISSUE -> "[자동 확인]";
            case IN_PROGRESS, SKIPPED, FAILED, ROLLED_BACK -> "[수동 확인 필요]";
        };
    }

    public String statusLabel() {
        return switch (status) {
            case APPLIED -> "적용 완료";
            case NO_ISSUE -> "정상 확인 (미교체)";
            case SKIPPED -> "건너뜀";
            case FAILED -> "실패";
            case IN_PROGRESS -> "진행 중";
            case ROLLED_BACK -> "되돌림";
        };
    }
}
