package com.million.data.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the student batch job on a fixed rate. Spring's scheduler is single-threaded by default,
 * so runs never overlap: if one takes longer than the interval, the next starts once it ends.
 * Set {@code batch.scheduler.enabled=false} to turn it off (for example in tests).
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "batch.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class StudentBatchScheduler {

    private final StudentBatchService studentBatchService;

    @Scheduled(initialDelayString = "${batch.scheduler.initial-delay:PT0S}",
               fixedRateString = "${batch.scheduler.fixed-rate:PT60M}")
    public void runBatch() {
        try {
            log.info("Running scheduled student batch processing...");
            studentBatchService.processStudentsInParallel();
        } catch (Exception e) {
            log.error("Error during scheduled batch:", e);
        }
    }
}
