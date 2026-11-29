package com.million.data.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tuning knobs for the batch job, bound from the {@code batch.*} properties.
 *
 * @param seedCount   students generated when the table is empty
 * @param chunkSize   students per sub-batch (also the page size for seeding and ID paging)
 * @param threads     worker threads processing sub-batches in parallel
 * @param workDelayMs simulated work per student, in milliseconds
 * @param maxAttempts how many times a failed master batch is run (first run + resumes) before a new one is started
 */
@ConfigurationProperties(prefix = "batch")
public record BatchProperties(
        @DefaultValue("10000") int seedCount,
        @DefaultValue("2000") int chunkSize,
        @DefaultValue("5") int threads,
        @DefaultValue("10") long workDelayMs,
        @DefaultValue("3") int maxAttempts) {

    public BatchProperties {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("batch.chunk-size must be > 0");
        }
        if (threads <= 0) {
            throw new IllegalArgumentException("batch.threads must be > 0");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("batch.max-attempts must be > 0");
        }
    }
}
