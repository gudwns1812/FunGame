package com.fungame.songquiz.storage;

import com.fungame.songquiz.enums.ReportAutoFixStatus;
import com.fungame.songquiz.enums.ReportAutoFixType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReportAutoFixRepository extends JpaRepository<ReportAutoFixEntity, Long> {

    Optional<ReportAutoFixEntity> findTopByReportIdOrderByIdDesc(Long reportId);

    boolean existsBySongIdAndFixTypeAndStatusInAndCreatedAtAfter(
            Long songId, ReportAutoFixType fixType, Collection<ReportAutoFixStatus> statuses, LocalDateTime since);

    long countByFixTypeInAndStatusInAndCreatedAtGreaterThanEqual(
            Collection<ReportAutoFixType> fixTypes, Collection<ReportAutoFixStatus> statuses,
            LocalDateTime startOfDay);

    @Query("select distinct f.beforeValue from ReportAutoFixEntity f"
            + " where f.songId = :songId and f.fixType = :fixType"
            + " and f.status in :statuses and f.beforeValue is not null")
    List<String> findPreviousValues(
            @Param("songId") Long songId,
            @Param("fixType") ReportAutoFixType fixType,
            @Param("statuses") Collection<ReportAutoFixStatus> statuses);
}
