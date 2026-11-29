package com.million.data.service;

import com.million.data.config.BatchProperties;
import com.million.data.entity.SubBatch;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class StudentBatchServiceTest {

    private final SubBatchRepository subBatchRepository = mock(SubBatchRepository.class);
    private final StudentBatchService service = new StudentBatchService(
            mock(StudentRepository.class), mock(MasterBatchRepository.class), subBatchRepository,
            new BatchProperties(10, 5, 1, 1));

    @AfterEach
    void cleanUp() throws InterruptedException {
        Thread.interrupted(); // clear any interrupt flag left by a test
        service.shutdownExecutor();
    }

    @Test
    void interruptedSubBatchIsMarkedFailedAndKeepsInterruptFlag() {
        SubBatch subBatch = SubBatch.builder().batchNumber(1).studentIds(List.of(1L, 2L)).build();

        Thread.currentThread().interrupt();

        assertThatThrownBy(() -> service.processSubBatch(subBatch)).isInstanceOf(InterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        assertThat(subBatch.getStatus()).isEqualTo(SubBatch.Status.FAILED);
        assertThat(subBatch.getStartTime()).isNotNull();
        assertThat(subBatch.getEndTime()).isNotNull();
    }

    @Test
    void completedSubBatchReturnsProcessedCount() throws InterruptedException {
        SubBatch subBatch = SubBatch.builder().batchNumber(1).studentIds(List.of(1L, 2L, 3L)).build();

        assertThat(service.processSubBatch(subBatch)).isEqualTo(3);
        assertThat(subBatch.getStatus()).isEqualTo(SubBatch.Status.COMPLETED);
    }
}
