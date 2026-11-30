package com.fungame.songquiz.domain.report;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReportPostProcessor {

    private final ReportAutoFixService reportAutoFixService;
    private final ReportNotifier reportNotifier;

    @Async
    public void process(Report report) {
        processOne(report);
    }

    @Async
    public void processBatch(List<Report> reports) {
        for (Report report : reports) {
            processOne(report);
        }
    }

    private void processOne(Report report) {
        ReportAutoFixOutcome outcome = null;
        try {
            outcome = reportAutoFixService.tryAutoFix(report).orElse(null);
        } catch (Exception e) {
            log.warn("신고 자동 처리 파이프라인이 실패해 수동 알림으로 넘긴다. reportId={}", report.getId(), e);
        }

        reportNotifier.notifyReport(report, outcome);
    }
}
