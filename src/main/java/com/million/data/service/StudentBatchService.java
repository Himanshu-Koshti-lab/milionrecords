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
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Service
@Slf4j
public class StudentBatchService {

    private final StudentRepository studentRepository;
    private final MasterBatchRepository masterBatchRepository;
    private final SubBatchRepository subBatchRepository;
    private final BatchProperties properties;
    private final ExecutorService triggerExecutor; // runs manually triggered batches off the request thread
    private final AtomicBoolean running = new AtomicBoolean(false);
    /** Worker pool of the run in progress, if any; each run gets its own, sized for that run. */
    private final AtomicReference<ExecutorService> workers = new AtomicReference<>();
    /** Set by {@link #stop(boolean)}: no new sub-batches start, and the run ends as INTERRUPTED. */
    private volatile boolean stopRequested;

    /**
     * How a run processes its sub-batches.
     *
     * @param threads        how many sub-batches run at the same time
     * @param virtualThreads virtual threads (one per sub-batch, at most {@code threads} at once) instead of a
     *                       fixed pool of {@code threads} platform threads
     */
    public record RunOptions(int threads, boolean virtualThreads) {}

    public StudentBatchService(StudentRepository studentRepository,
                               MasterBatchRepository masterBatchRepository,
                               SubBatchRepository subBatchRepository,
                               BatchProperties properties) {
        this.studentRepository = studentRepository;
        this.masterBatchRepository = masterBatchRepository;
        this.subBatchRepository = subBatchRepository;
        this.properties = properties;
        this.triggerExecutor = Executors.newSingleThreadExecutor();
    }

    public boolean isRunning() {
        return running.get();
    }

    /** Whether a stop was asked for and the run in progress has not ended yet. */
    public boolean isStopping() {
        return running.get() && stopRequested;
    }

    /**
     * Stops the run in progress. No new sub-batches start; the run ends as {@code INTERRUPTED}, so the next run for
     * the same count resumes it. With {@code now}, sub-batches already running are interrupted too (they end as
     * {@code FAILED} and are redone on resume); otherwise they are left to finish.
     *
     * @return {@code true} if a run was in progress and has been told to stop, {@code false} if nothing was running
     */
    public boolean stop(boolean now) {
        if (!running.get()) {
            return false;
        }
        stopRequested = true;
        log.warn("stop requested ({})", now ? "now: running sub-batches are interrupted" : "running sub-batches finish");
        if (now) {
            ExecutorService executor = workers.get();
            if (executor != null) {
                cancelAll(executor);
            }
        }
        return true;
    }

    /** Interrupts running tasks and cancels queued ones, so that every future of the run completes. */
    private static void cancelAll(ExecutorService executor) {
        for (Runnable never : executor.shutdownNow()) {
            if (never instanceof Future<?> f) {
                f.cancel(false); // queued tasks that will never run: complete their futures
            }
        }
    }

    public int defaultStudentCount() {
        return properties.studentCount();
    }

    public int maxStudentCount() {
        return properties.maxStudentCount();
    }

    public int defaultThreads() {
        return properties.threads();
    }

    public int maxThreads() {
        return properties.maxThreads();
    }

    public boolean defaultVirtualThreads() {
        return properties.virtualThreads();
    }

    private RunOptions defaultOptions() {
        return new RunOptions(properties.threads(), properties.virtualThreads());
    }

    /** Starts a background run over the default number of students. See {@link #triggerAsync(int)}. */
    public boolean triggerAsync() {
        return triggerAsync(properties.studentCount());
    }

    /**
     * Starts a batch run over {@code studentCount} students in the background, unless one is already running.
     *
     * @return {@code true} if a run was started, {@code false} if one is already in progress
     * @throws IllegalArgumentException if the count is not between 1 and {@code batch.max-student-count}
     */
    public boolean triggerAsync(int studentCount) {
        return triggerAsync(studentCount, defaultOptions());
    }

    /**
     * Starts a batch run over {@code studentCount} students in the background with the given threads, unless one
     * is already running.
     *
     * @return {@code true} if a run was started, {@code false} if one is already in progress
     * @throws IllegalArgumentException if the count or the thread count is out of range
     */
    public boolean triggerAsync(int studentCount, RunOptions options) {
        validateCount(studentCount);
        validateThreads(options.threads());
        if (running.get()) {
            return false;
        }
        triggerExecutor.submit(() -> processStudentsInParallel(studentCount, options));
        return true;
    }

    /** Runs one batch over the default number of students. See {@link #processStudentsInParallel(int)}. */
    public boolean processStudentsInParallel() {
        return processStudentsInParallel(properties.studentCount());
    }

    /**
     * Runs one batch over the first {@code studentCount} students (by ID), unless another run is already in
     * progress. Missing students are generated first. If the latest master batch did not complete, has attempts
     * left and asked for the same count, it is resumed: only its unfinished sub-batches are processed again.
     * Otherwise a new master batch is created.
     *
     * @return {@code true} if this call ran a batch, {@code false} if it was skipped because one was running
     * @throws IllegalArgumentException if the count is not between 1 and {@code batch.max-student-count}
     */
    public boolean processStudentsInParallel(int studentCount) {
        return processStudentsInParallel(studentCount, defaultOptions());
    }

    /**
     * Like {@link #processStudentsInParallel(int)}, with the given number and kind of threads.
     *
     * @throws IllegalArgumentException if the count or the thread count is out of range
     */
    public boolean processStudentsInParallel(int studentCount, RunOptions options) {
        validateCount(studentCount);
        validateThreads(options.threads());
        if (!running.compareAndSet(false, true)) {
            log.info("batch run skipped: another run is in progress");
            return false;
        }
        stopRequested = false;
        try {
            ensureStudents(studentCount);
            if (stopRequested) {
                log.warn("run for {} students stopped before any sub-batch started", studentCount);
                return true;
            }
            Optional<MasterBatch> resumable = findResumableMaster(studentCount);
            if (resumable.isPresent()) {
                resume(resumable.get(), options);
            } else {
                startNew(studentCount, options);
            }
            return true;
        } finally {
            running.set(false);
        }
    }

    private void validateCount(int studentCount) {
        if (studentCount < 1 || studentCount > properties.maxStudentCount()) {
            throw new IllegalArgumentException("Student count must be between 1 and "
                    + properties.maxStudentCount() + ", was " + studentCount + ".");
        }
    }

    private void validateThreads(int threads) {
        if (threads < 1 || threads > properties.maxThreads()) {
            throw new IllegalArgumentException("Threads must be between 1 and "
                    + properties.maxThreads() + ", was " + threads + ".");
        }
    }

    private Optional<MasterBatch> findResumableMaster(int studentCount) {
        return masterBatchRepository.findTopByOrderByMasterIdDesc()
                .filter(m -> m.getStatus() != MasterBatch.Status.COMPLETE)
                // a master whose sub-batches were never created has nothing to resume
                .filter(m -> m.getTotalSubBatches() != null)
                .filter(m -> {
                    if (m.getRequestedCount() != null && m.getRequestedCount() != studentCount) {
                        log.info("master {} (status {}) was for {} students, this run is for {}; starting a new master",
                                m.getMasterId(), m.getStatus(), m.getRequestedCount(), studentCount);
                        return false;
                    }
                    return true;
                })
                .filter(m -> {
                    int attempts = m.getAttempts() == null ? 1 : m.getAttempts();
                    if (attempts >= properties.maxAttempts()) {
                        log.warn("master {} gave up after {} attempts (status {}); starting a new master",
                                m.getMasterId(), attempts, m.getStatus());
                        return false;
                    }
                    return true;
                });
    }

    private void startNew(int studentCount, RunOptions options) {
        MasterBatch master = masterBatchRepository.save(MasterBatch.builder()
                .startTime(LocalDateTime.now())
                .status(MasterBatch.Status.START)
                .attempts(1)
                .requestedCount(studentCount)
                .threads(options.threads())
                .virtualThreads(options.virtualThreads())
                .build());
        log.info("add master record in table... {} with status {} for {} students",
                master.getMasterId(), master.getStatus(), studentCount);

        List<SubBatch> subBatches;
        try {
            subBatches = createSubBatches(master.getMasterId(), studentCount);
        } catch (RuntimeException e) {
            log.error("could not create sub-batches for master {}", master.getMasterId(), e);
            finish(master, MasterBatch.Status.INTERRUPTED, 0);
            return;
        }
        log.info("batch creation done....{}", subBatches.size());
        master.setTotalSubBatches(subBatches.size());
        execute(master, subBatches, 0, options);
    }

    private void resume(MasterBatch master, RunOptions options) {
        int attempt = (master.getAttempts() == null ? 1 : master.getAttempts()) + 1;
        List<SubBatch> unfinished = subBatchRepository.findUnfinishedByMasterId(master.getMasterId());
        long alreadyProcessed = subBatchRepository.countCompletedStudents(master.getMasterId());
        log.info("resuming master {} (attempt {}/{}, was {}): {} unfinished sub-batches, {} students already processed",
                master.getMasterId(), attempt, properties.maxAttempts(), master.getStatus(),
                unfinished.size(), alreadyProcessed);

        master.setAttempts(attempt);
        master.setEndTime(null);
        master.setThreads(options.threads());
        master.setVirtualThreads(options.virtualThreads());
        execute(master, unfinished, alreadyProcessed, options);
    }

    /**
     * A worker pool for one run. Platform threads: a fixed pool of {@code threads}. Virtual threads: one per
     * sub-batch, with a semaphore letting at most {@code threads} work at once.
     */
    private static ExecutorService newWorkers(RunOptions options) {
        return options.virtualThreads()
                ? Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("batch-vworker-", 1).factory())
                : Executors.newFixedThreadPool(options.threads(), Thread.ofPlatform().name("batch-worker-", 1).factory());
    }

    /** Processes the given sub-batches in parallel and records the outcome on the master. */
    private void execute(MasterBatch master, List<SubBatch> subBatches, long alreadyProcessed, RunOptions options) {
        long processed = alreadyProcessed;
        MasterBatch.Status finalStatus = MasterBatch.Status.INTERRUPTED;
        ExecutorService executor = newWorkers(options);
        workers.set(executor);
        Semaphore slots = new Semaphore(options.threads());
        try {
            master.setStatus(MasterBatch.Status.IN_PROGRESS);
            master = masterBatchRepository.save(master);
            log.info("master update {} with status {} ({} {} threads)", master.getMasterId(), master.getStatus(),
                    options.threads(), options.virtualThreads() ? "virtual" : "platform");

            List<Future<Integer>> futures = new ArrayList<>(subBatches.size());
            for (SubBatch subBatch : subBatches) {
                futures.add(executor.submit(() -> {
                    slots.acquire(); // a no-op limit for the fixed pool; the real limit for virtual threads
                    try {
                        if (stopRequested) {
                            return 0; // stopped: leave it NOT_STARTED for the resume
                        }
                        return processSubBatch(subBatch);
                    } finally {
                        slots.release();
                    }
                }));
            }

            boolean anyFailed = false;
            for (Future<Integer> future : futures) {
                try {
                    processed += future.get(); // waits for each task
                } catch (CancellationException e) {
                    anyFailed = true; // never ran: cancelled by stop(now)
                } catch (ExecutionException e) {
                    anyFailed = true;
                    if (stopRequested) {
                        log.info("sub-batch in master {} stopped: {}", master.getMasterId(), e.getCause().toString());
                    } else {
                        log.error("sub-batch failed in master {}", master.getMasterId(), e.getCause());
                    }
                }
            }
            finalStatus = anyFailed || stopRequested ? MasterBatch.Status.INTERRUPTED : MasterBatch.Status.COMPLETE;
            if (stopRequested) {
                log.warn("master {} stopped on request; the next run for the same count resumes it", master.getMasterId());
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("master {} interrupted while waiting for sub-batches", master.getMasterId());
        } catch (RuntimeException e) {
            log.error("Error during parallel processing: ", e);
        } finally {
            executor.shutdownNow(); // all futures are done here, unless this thread was interrupted
            workers.compareAndSet(executor, null);
            finish(master, finalStatus, processed);
        }
    }

    private void finish(MasterBatch master, MasterBatch.Status status, long processed) {
        master.setStatus(status);
        master.setProcessedCount(processed);
        master.setEndTime(LocalDateTime.now());
        masterBatchRepository.save(master);
        log.info("master process completed.... master {}: {} students processed, status {}",
                master.getMasterId(), processed, status);
    }

    /**
     * Makes sure at least {@code studentCount} students exist, generating the missing ones after the highest
     * existing ID. Inserts one chunk at a time, so the new students are never all in memory at once.
     */
    private void ensureStudents(int studentCount) {
        long existing = studentRepository.count();
        if (existing >= studentCount) {
            return;
        }
        int missing = (int) (studentCount - existing);
        long nextId = studentRepository.findMaxId() + 1;
        int chunk = properties.chunkSize();
        log.info("generating {} students ({} exist, run needs {})", missing, existing, studentCount);
        for (int done = 0; done < missing && !stopRequested; done += chunk) {
            int size = Math.min(chunk, missing - done);
            studentRepository.saveAll(Student.generateStudents(nextId + done, size));
        }
        log.info("seeded {} students", missing);
    }

    /**
     * Pages through the first {@code studentCount} student IDs with keyset pagination and stores one sub-batch
     * per page. Only IDs are loaded, never whole student rows.
     */
    private List<SubBatch> createSubBatches(Long masterId, int studentCount) {
        List<SubBatch> subBatches = new ArrayList<>();
        long lastId = Long.MIN_VALUE;
        int batchNumber = 0;
        int remaining = studentCount;
        while (remaining > 0) {
            List<Long> ids = studentRepository.findIdsAfter(lastId, Limit.of(Math.min(properties.chunkSize(), remaining)));
            if (ids.isEmpty()) {
                break;
            }
            remaining -= ids.size();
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
        subBatch.setEndTime(null);
        subBatchRepository.save(subBatch);

        try {
            for (Long ignored : subBatch.getStudentIds()) {
                simulateWork();
            }
            // one bulk UPDATE for the whole chunk; safe to repeat if the sub-batch is resumed
            int updated = studentRepository.markProcessed(subBatch.getStudentIds(), LocalDateTime.now());
            if (updated != subBatch.getStudentIds().size()) {
                log.warn("sub-batch {}: {} of {} students updated (missing rows were deleted?)",
                        subBatch.getBatchNumber(), updated, subBatch.getStudentIds().size());
            }
            subBatch.setStatus(SubBatch.Status.COMPLETED);
            log.info("batch task processing.... completed (sub-batch {}, {} students marked processed)",
                    subBatch.getBatchNumber(), updated);
            return updated;
        } catch (InterruptedException | RuntimeException e) {
            subBatch.setStatus(SubBatch.Status.FAILED);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw e;
        } finally {
            subBatch.setEndTime(LocalDateTime.now());
            // An interrupted thread (stop now, shutdown) cannot get a pooled connection: save first, then restore it.
            boolean interrupted = Thread.interrupted();
            try {
                subBatchRepository.save(subBatch);
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void simulateWork() throws InterruptedException {
        if (properties.workDelayMs() > 0) {
            Thread.sleep(properties.workDelayMs()); // simulate per-student task
        }
    }

    @PreDestroy
    void shutdownExecutor() throws InterruptedException {
        triggerExecutor.shutdown();
        ExecutorService executor = workers.get();
        if (executor != null) {
            executor.shutdown();
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }
        triggerExecutor.shutdownNow();
        log.info("Student batch worker pool shut down.");
    }
}
