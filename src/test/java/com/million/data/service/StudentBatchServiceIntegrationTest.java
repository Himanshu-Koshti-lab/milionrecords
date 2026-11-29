package com.million.data.service;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.SubBatch;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:batch;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "batch.scheduler.enabled=false",
        "batch.seed-count=1050",
        "batch.chunk-size=200",
        "batch.threads=3",
        "batch.work-delay-ms=0",
        "batch.max-attempts=3"
})
class StudentBatchServiceIntegrationTest {

    @Autowired
    private StudentBatchService service;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private MasterBatchRepository masterBatchRepository;
    @Autowired
    private SubBatchRepository subBatchRepository;

    @BeforeEach
    void clearBatches() {
        subBatchRepository.deleteAll();
        masterBatchRepository.deleteAll();
    }

    @Test
    void processesAllStudentsAndTracksEverySubBatch() {
        assertThat(service.processStudentsInParallel()).isTrue();

        assertThat(studentRepository.count()).isEqualTo(1050);

        List<MasterBatch> masters = masterBatchRepository.findAll();
        assertThat(masters).hasSize(1);
        MasterBatch master = masters.getFirst();
        assertThat(master.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE);
        assertThat(master.getAttempts()).isEqualTo(1);
        assertThat(master.getProcessedCount()).isEqualTo(1050);
        assertThat(master.getTotalSubBatches()).isEqualTo(6); // 5 x 200 + 1 x 50
        assertThat(master.getEndTime()).isAfterOrEqualTo(master.getStartTime());

        List<SubBatch> subBatches = subBatchRepository.findAll();
        assertThat(subBatches).hasSize(6).allSatisfy(sb -> {
            assertThat(sb.getStatus()).isEqualTo(SubBatch.Status.COMPLETED);
            assertThat(sb.getStartTime()).isNotNull();
            assertThat(sb.getEndTime()).isAfterOrEqualTo(sb.getStartTime());
            assertThat(sb.getMasterBatch_id()).isEqualTo(master.getMasterId());
        });
        assertThat(subBatches.stream().mapToInt(sb -> sb.getStudentIds().size()).sum()).isEqualTo(1050);
        assertThat(subBatches.stream().flatMap(sb -> sb.getStudentIds().stream()).distinct().count()).isEqualTo(1050);

        // every student was stamped by the per-chunk bulk update, within the run's time window
        assertThat(studentRepository.countByProcessedAtIsNull()).isZero();
        assertThat(studentRepository.findAll()).allSatisfy(s ->
                assertThat(s.getProcessedAt()).isBetween(master.getStartTime(), master.getEndTime()));
    }

    @Test
    void completedMasterIsNotResumed() {
        service.processStudentsInParallel();
        service.processStudentsInParallel();

        assertThat(masterBatchRepository.findAll()).hasSize(2)
                .allSatisfy(m -> assertThat(m.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE));
    }

    @Test
    void interruptedMasterIsResumedAndOnlyUnfinishedSubBatchesRerun() {
        service.processStudentsInParallel(); // make sure students exist
        clearBatches();

        MasterBatch master = interruptedMaster(1);
        SubBatch done = subBatch(master, 1, SubBatch.Status.COMPLETED, 1, 100);
        SubBatch failed = subBatch(master, 2, SubBatch.Status.FAILED, 101, 150);
        SubBatch neverStarted = subBatch(master, 3, SubBatch.Status.NOT_STARTED, 151, 200);
        SubBatch stuck = subBatch(master, 4, SubBatch.Status.IN_PROGRESS, 201, 210);
        LocalDateTime doneEnd = done.getEndTime();

        assertThat(service.processStudentsInParallel()).isTrue();

        assertThat(masterBatchRepository.findAll()).hasSize(1); // resumed, no new master
        MasterBatch resumed = masterBatchRepository.findById(master.getMasterId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE);
        assertThat(resumed.getAttempts()).isEqualTo(2);
        assertThat(resumed.getProcessedCount()).isEqualTo(210); // 100 already done + 50 + 50 + 10

        assertThat(subBatchRepository.findByMasterId(master.getMasterId()))
                .allSatisfy(sb -> assertThat(sb.getStatus()).isEqualTo(SubBatch.Status.COMPLETED));
        // the completed sub-batch was not processed again
        SubBatch doneAfter = subBatchRepository.findById(done.getId()).orElseThrow();
        assertThat(doneAfter.getEndTime()).isEqualTo(doneEnd);
        assertThat(List.of(failed, neverStarted, stuck)).allSatisfy(sb ->
                assertThat(subBatchRepository.findById(sb.getId()).orElseThrow().getEndTime()).isNotNull());
    }

    @Test
    void masterOutOfAttemptsIsLeftAloneAndANewMasterStarts() {
        service.processStudentsInParallel(); // make sure students exist
        clearBatches();

        MasterBatch master = interruptedMaster(3); // == max-attempts
        subBatch(master, 1, SubBatch.Status.FAILED, 1, 10);

        service.processStudentsInParallel();

        MasterBatch old = masterBatchRepository.findById(master.getMasterId()).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(MasterBatch.Status.INTERRUPTED);
        assertThat(old.getAttempts()).isEqualTo(3);

        MasterBatch latest = masterBatchRepository.findTopByOrderByMasterIdDesc().orElseThrow();
        assertThat(latest.getMasterId()).isNotEqualTo(master.getMasterId());
        assertThat(latest.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE);
        assertThat(latest.getProcessedCount()).isEqualTo(1050);
    }

    private MasterBatch interruptedMaster(int attempts) {
        return masterBatchRepository.save(MasterBatch.builder()
                .startTime(LocalDateTime.now().minusMinutes(5))
                .endTime(LocalDateTime.now().minusMinutes(4))
                .status(MasterBatch.Status.INTERRUPTED)
                .attempts(attempts)
                .totalSubBatches(4)
                .processedCount(100L)
                .build());
    }

    private SubBatch subBatch(MasterBatch master, int number, SubBatch.Status status, long firstId, long lastId) {
        boolean finished = status == SubBatch.Status.COMPLETED || status == SubBatch.Status.FAILED;
        return subBatchRepository.save(SubBatch.builder()
                .batchNumber(number)
                .masterBatch_id(master.getMasterId())
                .studentIds(LongStream.rangeClosed(firstId, lastId).boxed().toList())
                .status(status)
                .startTime(status == SubBatch.Status.NOT_STARTED ? null : LocalDateTime.now().minusMinutes(5))
                .endTime(finished ? LocalDateTime.now().minusMinutes(4).withNano(0) : null)
                .build());
    }
}
