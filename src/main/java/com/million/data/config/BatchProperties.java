package com.million.data.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tuning knobs for the batch job, bound from the {@code batch.*} properties.
 *
 * @param studentCount    students processed by a run when no count is given (scheduled runs, and the UI's default)
 * @param maxStudentCount the largest count a run may ask for
 * @param chunkSize       students per sub-batch (also the page size for seeding and ID paging)
 * @param threads         sub-batches processed in parallel when a run does not choose (scheduled runs, the UI's default)
 * @param workDelayMs     simulated work per student, in milliseconds
 * @param maxAttempts     how many times a failed master batch is run (first run + resumes) before a new one is started
 * @param maxThreads      the most parallel threads a run may ask for
 * @param virtualThreads  whether runs that do not choose use virtual threads instead of platform threads
 */
@ConfigurationProperties(prefix = "batch")
public record BatchProperties(
        @DefaultValue("100000") int studentCount,
        @DefaultValue("2000000") int maxStudentCount,
        @DefaultValue("2000") int chunkSize,
        @DefaultValue("5") int threads,
        @DefaultValue("10") long workDelayMs,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("100") int maxThreads,
        @DefaultValue("false") boolean virtualThreads) {

    public BatchProperties {
        if (maxStudentCount <= 0) {
            throw new IllegalArgumentException("batch.max-student-count must be > 0");
        }
        if (studentCount <= 0 || studentCount > maxStudentCount) {
            throw new IllegalArgumentException("batch.student-count must be between 1 and batch.max-student-count");
        }
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("batch.chunk-size must be > 0");
        }
        if (maxThreads <= 0) {
            throw new IllegalArgumentException("batch.max-threads must be > 0");
        }
        if (threads <= 0 || threads > maxThreads) {
            throw new IllegalArgumentException("batch.threads must be between 1 and batch.max-threads");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("batch.max-attempts must be > 0");
        }
    }
}
