package com.million.data.service;

import com.million.data.config.BatchProperties;
import com.million.data.entity.MasterBatch;
import com.million.data.entity.Student;
import com.million.data.entity.SubBatch;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class StudentBatchService {

    private final StudentRepository studentRepository;
    private final MasterBatchRepository masterBatchRepository;
    private final SubBatchRepository subBatchRepository;
    private final BatchProperties properties;
    private final ExecutorService executor; // processing threads

    public StudentBatchService(StudentRepository studentRepository,
                               MasterBatchRepository masterBatchRepository,
                               SubBatchRepository subBatchRepository,
                               BatchProperties properties) {
        this.studentRepository = studentRepository;
        this.masterBatchRepository = masterBatchRepository;
        this.subBatchRepository = subBatchRepository;
        this.properties = properties;
        this.executor = Executors.newFixedThreadPool(properties.threads());
    }

    public void processStudentsInParallel() {
        seedStudentsIfEmpty();

        MasterBatch master = masterBatchRepository.save(MasterBatch.builder()
                .startTime(LocalDateTime.now())
                .status(MasterBatch.Status.START)
                .build());
        log.info("add master record in table... {} with status {}", master.getMasterId(), master.getStatus());

        long processed = 0;
        try {
            List<SubBatch> subBatches = createSubBatches(master.getMasterId());
            log.info("batch creation done....{}", subBatches.size());

            master.setTotalSubBatches(subBatches.size());
            master.setStatus(MasterBatch.Status.IN_PROGRESS);
            master = masterBatchRepository.save(master);
            log.info("master update {} with status {}", master.getMasterId(), master.getStatus());

            List<Future<Integer>> futures = new ArrayList<>(subBatches.size());
            for (SubBatch subBatch : subBatches) {
                futures.add(executor.submit(() -> processSubBatch(subBatch)));
            }

            boolean anyFailed = false;
            for (Future<Integer> future : futures) {
                try {
                    processed += future.get(); // waits for each task
                } catch (ExecutionException e) {
                    anyFailed = true;
                    log.error("sub-batch failed in master {}", master.getMasterId(), e.getCause());
                }
            }

            master.setStatus(anyFailed ? MasterBatch.Status.INTERRUPTED : MasterBatch.Status.COMPLETE);
            log.info("master process completed.... {} students processed, status {}", processed, master.getStatus());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("master {} interrupted while waiting for sub-batches", master.getMasterId());
            master.setStatus(MasterBatch.Status.INTERRUPTED);
        } catch (RuntimeException e) {
            log.error("Error during parallel processing: ", e);
            master.setStatus(MasterBatch.Status.INTERRUPTED);
        } finally {
            master.setProcessedCount(processed);
            master.setEndTime(LocalDateTime.now());
            masterBatchRepository.save(master);
            log.info("master process completed.... updated master {}", master.getMasterId());
        }
    }

    /** Fills the students table in chunks, so the whole seed set is never in memory at once. */
    private void seedStudentsIfEmpty() {
        if (studentRepository.count() > 0) {
            return;
        }
        int total = properties.seedCount();
        int chunk = properties.chunkSize();
        for (int start = 0; start < total; start += chunk) {
            int size = Math.min(chunk, total - start);
            studentRepository.saveAll(Student.generateStudents(start + 1L, size));
        }
        log.info("seeded {} students", total);
    }

    /**
     * Pages through student IDs with keyset pagination and stores one sub-batch per page.
     * Only IDs are loaded, never whole student rows.
     */
    private List<SubBatch> createSubBatches(Long masterId) {
        List<SubBatch> subBatches = new ArrayList<>();
        long lastId = Long.MIN_VALUE;
        int batchNumber = 0;
        while (true) {
            List<Long> ids = studentRepository.findIdsAfter(lastId, Limit.of(properties.chunkSize()));
            if (ids.isEmpty()) {
                break;
            }
            subBatches.add(SubBatch.builder()
                    .batchNumber(++batchNumber)
                    .studentIds(ids)
                    .status(SubBatch.Status.NOT_STARTED)
                    .masterBatch_id(masterId)
                    .build());
            lastId = ids.getLast();
        }
        return subBatchRepository.saveAll(subBatches);
    }

    /** Processes one sub-batch and records its status and timings. Returns the number of students processed. */
    int processSubBatch(SubBatch subBatch) throws InterruptedException {
        log.info("batch task processing.... started (sub-batch {})", subBatch.getBatchNumber());
        subBatch.setStatus(SubBatch.Status.IN_PROGRESS);
        subBatch.setStartTime(LocalDateTime.now());
        subBatchRepository.save(subBatch);

        try {
            for (Long ignored : subBatch.getStudentIds()) {
                simulateWork();
            }
            subBatch.setStatus(SubBatch.Status.COMPLETED);
            log.info("batch task processing.... completed (sub-batch {})", subBatch.getBatchNumber());
            return subBatch.getStudentIds().size();
        } catch (InterruptedException | RuntimeException e) {
            subBatch.setStatus(SubBatch.Status.FAILED);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw e;
        } finally {
            subBatch.setEndTime(LocalDateTime.now());
            subBatchRepository.save(subBatch);
        }
    }

    private void simulateWork() throws InterruptedException {
        if (properties.workDelayMs() > 0) {
            Thread.sleep(properties.workDelayMs()); // simulate per-student task
        }
    }

    @PreDestroy
    void shutdownExecutor() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
            executor.shutdownNow();
        }
        log.info("Student batch worker pool shut down.");
    }
}
