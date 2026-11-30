package com.fungame.songquiz.domain.report;

public interface ReportNotifier {

    default void notifyReport(Report report) {
        notifyReport(report, null);
    }

    void notifyReport(Report report, ReportAutoFixOutcome outcome);
}
