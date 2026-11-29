package com.million.data.service;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.SubBatch;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs real batches with a small per-student delay, so sub-batches overlap, and checks that a run never has
 * more sub-batches in flight than the threads it asked for, on platform and on virtual threads.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:threads;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "batch.scheduler.enabled=false",
        "batch.student-count=1000",
        "batch.max-student-count=5000",
        "batch.chunk-size=100",        // 10 sub-batches
        "batch.threads=3",
        "batch.max-threads=20",
        "batch.work-delay-ms=1",       // about 100 ms per sub-batch
        "batch.max-attempts=3"
})
class StudentBatchThreadsIntegrationTest {

    @Autowired
    private StudentBatchService service;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private MasterBatchRepository masterBatchRepository;
    @Autowired
    private SubBatchRepository subBatchRepository;

    @BeforeEach
    void startFromEmptyTables() {
        subBatchRepository.deleteAll();
        masterBatchRepository.deleteAll();
        studentRepository.deleteAllInBatch();
    }

    @ParameterizedTest(name = "{0} threads, virtual={1}")
    @CsvSource({"1, false", "3, false", "3, true", "20, true"})
    void runUsesTheChosenThreadsAndNeverExceedsThem(int threads, boolean virtual) {
        assertThat(service.processStudentsInParallel(1000, new StudentBatchService.RunOptions(threads, virtual))).isTrue();

        MasterBatch master = masterBatchRepository.findTopByOrderByMasterIdDesc().orElseThrow();
        assertThat(master.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE);
        assertThat(master.getProcessedCount()).isEqualTo(1000);
        assertThat(master.getThreads()).isEqualTo(threads);
        assertThat(master.getVirtualThreads()).isEqualTo(virtual);

        List<SubBatch> subs = subBatchRepository.findAll();
        assertThat(subs).hasSize(10).allMatch(s -> s.getStatus() == SubBatch.Status.COMPLETED);
        int peak = peakOverlap(subs);
        assertThat(peak).isLessThanOrEqualTo(threads);
        if (threads > 1) {
            assertThat(peak).as("sub-batches should run in parallel").isGreaterThan(1);
        }
    }

    @ParameterizedTest(name = "default threads come from batch.threads ({0})")
    @CsvSource({"3"})
    void runWithoutOptionsUsesTheConfiguredDefaults(int configured) {
        assertThat(service.processStudentsInParallel(1000)).isTrue();

        MasterBatch master = masterBatchRepository.findTopByOrderByMasterIdDesc().orElseThrow();
        assertThat(master.getThreads()).isEqualTo(configured);
        assertThat(master.getVirtualThreads()).isFalse();
        assertThat(peakOverlap(subBatchRepository.findAll())).isLessThanOrEqualTo(configured);
    }

    @Test
    void stopLetsRunningSubBatchesFinishStartsNoMoreAndTheNextRunResumes() throws Exception {
        var options = new StudentBatchService.RunOptions(1, false); // one at a time: ~1 s for 10 sub-batches
        Thread run = startInBackground(options);
        awaitASubBatchInProgress();

        assertThat(service.stop(false)).isTrue();
        assertThat(service.isStopping()).isTrue();
        run.join(TimeUnit.SECONDS.toMillis(10));
        assertThat(run.isAlive()).isFalse();
        assertThat(service.isRunning()).isFalse();
        assertThat(service.isStopping()).isFalse();

        MasterBatch master = masterBatchRepository.findTopByOrderByMasterIdDesc().orElseThrow();
        assertThat(master.getStatus()).isEqualTo(MasterBatch.Status.INTERRUPTED);
        List<SubBatch> subs = subBatchRepository.findAll();
        assertThat(subs).noneMatch(s -> s.getStatus() == SubBatch.Status.FAILED || s.getStatus() == SubBatch.Status.IN_PROGRESS);
        long done = subs.stream().filter(s -> s.getStatus() == SubBatch.Status.COMPLETED).count();
        assertThat(done).as("the running sub-batch finished, later ones did not start").isBetween(1L, 9L);
        assertThat(master.getProcessedCount()).isEqualTo(done * 100);

        assertResumesToCompletion(master.getMasterId(), options);
    }

    @ParameterizedTest(name = "virtual={0}")
    @CsvSource({"false", "true"})
    void stopNowInterruptsRunningSubBatchesWithoutHangingAndTheNextRunResumes(boolean virtual) throws Exception {
        var options = new StudentBatchService.RunOptions(2, virtual);
        Thread run = startInBackground(options);
        awaitASubBatchInProgress();

        assertThat(service.stop(true)).isTrue();
        run.join(TimeUnit.SECONDS.toMillis(10));
        assertThat(run.isAlive()).as("the run must end, not wait on cancelled sub-batches").isFalse();
        assertThat(service.isRunning()).isFalse();

        MasterBatch master = masterBatchRepository.findTopByOrderByMasterIdDesc().orElseThrow();
        assertThat(master.getStatus()).isEqualTo(MasterBatch.Status.INTERRUPTED);
        List<SubBatch> subs = subBatchRepository.findAll();
        assertThat(subs).as("interrupted sub-batches are recorded as FAILED, not left IN_PROGRESS")
                .noneMatch(s -> s.getStatus() == SubBatch.Status.IN_PROGRESS)
                .anyMatch(s -> s.getStatus() == SubBatch.Status.FAILED);
        assertThat(subs).filteredOn(s -> s.getStatus() == SubBatch.Status.COMPLETED).hasSizeLessThan(10);

        assertResumesToCompletion(master.getMasterId(), options);
    }

    @Test
    void stopWithNothingRunningReturnsFalse() {
        assertThat(service.stop(false)).isFalse();
        assertThat(service.stop(true)).isFalse();
        assertThat(service.isStopping()).isFalse();
    }

    private Thread startInBackground(StudentBatchService.RunOptions options) {
        Thread t = new Thread(() -> service.processStudentsInParallel(1000, options));
        t.start();
        return t;
    }

    private void awaitASubBatchInProgress() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (subBatchRepository.findAll().stream().anyMatch(s -> s.getStatus() == SubBatch.Status.IN_PROGRESS)) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("no sub-batch started");
    }

    private void assertResumesToCompletion(Long masterId, StudentBatchService.RunOptions options) {
        assertThat(service.processStudentsInParallel(1000, options)).isTrue();
        MasterBatch resumed = masterBatchRepository.findTopByOrderByMasterIdDesc().orElseThrow();
        assertThat(resumed.getMasterId()).as("same master, resumed").isEqualTo(masterId);
        assertThat(resumed.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE);
        assertThat(resumed.getAttempts()).isEqualTo(2);
        assertThat(resumed.getProcessedCount()).isEqualTo(1000);
        assertThat(subBatchRepository.findAll()).allMatch(s -> s.getStatus() == SubBatch.Status.COMPLETED);
    }

    /** The most sub-batches that were running at the same moment, from their start and end times. */
    private static int peakOverlap(List<SubBatch> subs) {
        record Edge(LocalDateTime at, int delta) {}
        List<Edge> edges = new ArrayList<>();
        for (SubBatch s : subs) {
            edges.add(new Edge(s.getStartTime(), +1));
            edges.add(new Edge(s.getEndTime(), -1));
        }
        // at equal times, count ends before starts: a sub-batch that ends as another starts did not overlap it
        edges.sort((a, b) -> a.at().equals(b.at()) ? Integer.compare(a.delta(), b.delta()) : a.at().compareTo(b.at()));
        int running = 0, peak = 0;
        for (Edge e : edges) {
            running += e.delta();
            peak = Math.max(peak, running);
        }
        return peak;
    }
}
