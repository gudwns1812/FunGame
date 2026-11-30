package com.fungame.songquiz.domain.report;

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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReportPostProcessorTest {

    @Mock
    private ReportAutoFixService autoFixService;

    @Mock
    private ReportNotifier reportNotifier;

    private ReportPostProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new ReportPostProcessor(autoFixService, reportNotifier);
    }

    @Test
    @DisplayName("자동 수정 결과를 신고 알림에 함께 실어 보낸다.")
    void notifiesWithAutoFixOutcome() {
        Report report = sampleReport(10L);
        ReportAutoFixOutcome outcome = new ReportAutoFixOutcome(
                1L, ReportAutoFixType.VIDEO, ReportAutoFixStatus.APPLIED, "old", "new", "교체했다");
        given(autoFixService.tryAutoFix(report)).willReturn(Optional.of(outcome));

        processor.process(report);

        verify(reportNotifier).notifyReport(report, outcome);
    }

    @Test
    @DisplayName("자동 수정 파이프라인이 예외를 던져도 기존 신고 알림은 반드시 보낸다.")
    void stillNotifiesWhenAutoFixThrows() {
        Report report = sampleReport(10L);
        given(autoFixService.tryAutoFix(report)).willThrow(new RuntimeException("boom"));

        processor.process(report);

        verify(reportNotifier).notifyReport(report, null);
    }

    @Test
    @DisplayName("일괄 처리 시 목록의 신고를 순서대로 실행하고 각각 알림을 보낸다.")
    void processesBatchSequentially() {
        Report first = sampleReport(10L);
        Report second = sampleReport(11L);
        ReportAutoFixOutcome outcome = new ReportAutoFixOutcome(
                2L, ReportAutoFixType.VIDEO, ReportAutoFixStatus.NO_ISSUE, "old", null, "정상");
        given(autoFixService.tryAutoFix(first)).willThrow(new RuntimeException("first failed"));
        given(autoFixService.tryAutoFix(second)).willReturn(Optional.of(outcome));

        processor.processBatch(List.of(first, second));

        verify(reportNotifier).notifyReport(first, null);
        verify(reportNotifier).notifyReport(second, outcome);
    }

    private static Report sampleReport(Long reportId) {
        return Report.restore(reportId, 1L, "신고자", ReportSource.IN_GAME, ReportReason.CONTENT_NOT_SHOWN, null,
                new ReportContext(GameType.SONG, "KPOP", 777L, 42L, 1, 5, "old", "비비 - 밤양갱", "비비 - ㅂㅇㄱ"),
                ReportStatus.OPEN, LocalDateTime.of(2026, 11, 29, 12, 0), List.of());
    }
}
