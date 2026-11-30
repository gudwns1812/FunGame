package com.fungame.songquiz.storage;

import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "report_auto_fix")
public class ReportAutoFixEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "report_id", nullable = false)
    private ReportEntity report;

    @Column(nullable = false)
    private Long songId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReportAutoFixType fixType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReportAutoFixStatus status;

    @Column(columnDefinition = "TEXT")
    private String beforeValue;

    @Column(columnDefinition = "TEXT")
    private String afterValue;

    @Column(columnDefinition = "TEXT")
    private String reason;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private LocalDateTime rolledBackAt;

    private ReportAutoFixEntity(ReportEntity report, Long songId, ReportAutoFixType fixType,
                                ReportAutoFixStatus status, String beforeValue, String reason,
                                LocalDateTime createdAt) {
        this.report = report;
        this.songId = songId;
        this.fixType = fixType;
        this.status = status;
        this.beforeValue = beforeValue;
        this.reason = reason;
        this.createdAt = createdAt;
    }

    public static ReportAutoFixEntity inProgress(ReportEntity report, Long songId, ReportAutoFixType fixType,
                                                 String beforeValue, LocalDateTime createdAt) {
        return new ReportAutoFixEntity(
                report, songId, fixType, ReportAutoFixStatus.IN_PROGRESS, beforeValue, null, createdAt);
    }

    public static ReportAutoFixEntity recorded(ReportEntity report, Long songId, ReportAutoFixType fixType,
                                               ReportAutoFixStatus status, String beforeValue, String reason,
                                               LocalDateTime createdAt) {
        return new ReportAutoFixEntity(report, songId, fixType, status, beforeValue, reason, createdAt);
    }

    public void apply(String afterValue, String reason) {
        this.status = ReportAutoFixStatus.APPLIED;
        this.afterValue = afterValue;
        this.reason = reason;
    }

    public void markNoIssue(String reason) {
        this.status = ReportAutoFixStatus.NO_ISSUE;
        this.reason = reason;
    }

    public void markSkipped(String reason) {
        this.status = ReportAutoFixStatus.SKIPPED;
        this.reason = reason;
    }

    public void markFailed(String reason) {
        this.status = ReportAutoFixStatus.FAILED;
        this.reason = reason;
    }

    public void markRolledBack(LocalDateTime rolledBackAt) {
        this.status = ReportAutoFixStatus.ROLLED_BACK;
        this.rolledBackAt = rolledBackAt;
    }
}
