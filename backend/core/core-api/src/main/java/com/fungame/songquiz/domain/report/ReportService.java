package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.domain.room.GameRoomManager;
import com.fungame.songquiz.domain.session.GameSessionManager;
import com.fungame.songquiz.enums.GameType;
import com.fungame.songquiz.enums.ReportStatus;
import com.fungame.songquiz.support.error.CoreException;
import com.fungame.songquiz.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ReportService {

    static final int MAX_REPORTS_PER_MINUTE = 5;

    private final GameRoomManager gameRoomManager;
    private final GameSessionManager gameSessionManager;
    private final ReportReader reportReader;
    private final ReportWriter reportWriter;
    private final ReportPostProcessor reportPostProcessor;
    private final Clock clock;

    public void receive(Long memberId, ReportCommand command) {
        validateReporterIsInRoom(memberId, command.roomId());
        validateNotTooFrequent(memberId);

        Report report = Report.open(memberId, command.source(), command.reason(), command.detail(),
                contextOf(command.roomId(), command.gameType()));
        boolean alreadyFiled = alreadyFiled(memberId, report);

        Long reportId = reportWriter.append(report);

        if (!alreadyFiled) {
            reportPostProcessor.process(report.withId(reportId));
        }
    }

    public List<Report> findMyReports(Long memberId) {
        return reportReader.findMine(memberId);
    }

    public List<Report> findAllReports(ReportStatus status) {
        return reportReader.findAll(status);
    }

    public void comment(Long adminId, Long reportId, String content) {
        ReportComment comment = ReportComment.write(reportId, adminId, content);
        reportReader.findById(reportId);

        reportWriter.appendComment(comment);
    }

    public void changeStatus(Long reportId, ReportStatus status) {
        Report report = reportReader.findById(reportId);
        report.changeStatus(status);

        reportWriter.changeStatus(report);
    }

    public int processPendingAutoFixes() {
        Map<String, Report> deduplicated = new LinkedHashMap<>();
        for (Report report : reportReader.findAll(ReportStatus.OPEN)) {
            if (!ReportAutoFixService.isEligible(report)) {
                continue;
            }
            String key = report.getContext().contentId() + ":" + report.getReason().name();
            deduplicated.putIfAbsent(key, report);
        }

        List<Report> targets = List.copyOf(deduplicated.values());
        if (!targets.isEmpty()) {
            reportPostProcessor.processBatch(targets);
        }

        return targets.size();
    }

    private boolean alreadyFiled(Long memberId, Report report) {
        return report.pointsAtContent()
                && reportReader.existsSameReport(memberId, report.getContext().contentId(), report.getReason());
    }

    private void validateReporterIsInRoom(Long memberId, Long roomId) {
        if (roomId != null && !gameRoomManager.hasPlayer(roomId, memberId)) {
            throw new CoreException(ErrorType.REPORT_NOT_IN_ROOM);
        }
    }

    private void validateNotTooFrequent(Long memberId) {
        LocalDateTime aMinuteAgo = LocalDateTime.now(clock).minusMinutes(1);

        if (reportReader.countSince(memberId, aMinuteAgo) >= MAX_REPORTS_PER_MINUTE) {
            throw new CoreException(ErrorType.REPORT_RATE_LIMIT_EXCEEDED);
        }
    }

    private ReportContext contextOf(Long roomId, GameType declaredGameType) {
        if (roomId == null) {
            return ReportContext.outsideGame(null, declaredGameType);
        }

        return gameSessionManager.find(roomId)
                .map(session -> ReportContext.of(roomId, session))
                .orElseGet(() -> ReportContext.outsideGame(roomId, gameRoomManager.getGameType(roomId)));
    }
}
