package com.million.data.entity.repository;

import com.million.data.entity.SubBatch;
import com.million.data.entity.SubBatchSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SubBatchRepository extends JpaRepository<SubBatch, Long> {

    @Query("select s from SubBatch s where s.masterBatch_id = :masterId order by s.batchNumber")
    List<SubBatch> findByMasterId(@Param("masterId") Long masterId);

    /** Sub-batches of a master without their student IDs: only the count is read. */
    @Query("select new com.million.data.entity.SubBatchSummary(s.id, s.batchNumber, s.status, s.startTime, s.endTime, "
            + "s.masterBatch_id, array_length(s.studentIds)) "
            + "from SubBatch s where s.masterBatch_id = :masterId order by s.batchNumber")
    List<SubBatchSummary> findSummariesByMasterId(@Param("masterId") Long masterId);

    /** Sub-batches of a master that did not complete: NOT_STARTED, IN_PROGRESS (run died) or FAILED. */
    @Query("select s from SubBatch s where s.masterBatch_id = :masterId and s.status <> com.million.data.entity.SubBatch.Status.COMPLETED order by s.batchNumber")
    List<SubBatch> findUnfinishedByMasterId(@Param("masterId") Long masterId);

    /** Total number of students in a master's COMPLETED sub-batches. */
    @Query(value = "select coalesce(sum(cardinality(student_id)), 0) from sub_batch_table "
            + "where master_batch_id = :masterId and status = 'COMPLETED'", nativeQuery = true)
    long countCompletedStudents(@Param("masterId") Long masterId);
}
