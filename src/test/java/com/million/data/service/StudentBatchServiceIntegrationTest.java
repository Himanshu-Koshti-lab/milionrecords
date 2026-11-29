package com.million.data.service;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.SubBatch;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:batch;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "batch.scheduler.enabled=false",
        "batch.seed-count=1050",
        "batch.chunk-size=200",
        "batch.threads=3",
        "batch.work-delay-ms=0"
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

    @Test
    void processesAllStudentsAndTracksEverySubBatch() {
        service.processStudentsInParallel();

        assertThat(studentRepository.count()).isEqualTo(1050);

        List<MasterBatch> masters = masterBatchRepository.findAll();
        assertThat(masters).hasSize(1);
        MasterBatch master = masters.getFirst();
        assertThat(master.getStatus()).isEqualTo(MasterBatch.Status.COMPLETE);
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
    }
}
