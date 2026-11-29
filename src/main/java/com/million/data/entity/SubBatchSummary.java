package com.million.data.entity;

import java.time.LocalDateTime;

/**
 * A sub-batch without its student IDs, for the monitoring endpoints. Reading the full entities would load every
 * student ID of the run (up to two million) on each poll; this reads only the array length.
 */
public record SubBatchSummary(
        Long id,
        Integer batchNumber,
        SubBatch.Status status,
        LocalDateTime startTime,
        LocalDateTime endTime,
        Long masterBatch_id,
        Integer studentCount) {
}
