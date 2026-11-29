package com.million.data.service;

import com.million.data.config.BatchProperties;
import com.million.data.entity.SubBatch;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentBatchServiceTest {

    private final StudentRepository studentRepository = mock(StudentRepository.class);
    private final SubBatchRepository subBatchRepository = mock(SubBatchRepository.class);
    private final StudentBatchService service = new StudentBatchService(
            studentRepository, mock(MasterBatchRepository.class), subBatchRepository,
            new BatchProperties(10, 100, 5, 1, 1, 3, 8, false));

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
        verify(studentRepository, never()).markProcessed(anyList(), any());
    }

    @Test
    void completedSubBatchReturnsProcessedCount() throws InterruptedException {
        List<Long> ids = List.of(1L, 2L, 3L);
        SubBatch subBatch = SubBatch.builder().batchNumber(1).studentIds(ids).build();
        when(studentRepository.markProcessed(org.mockito.ArgumentMatchers.eq(ids), any())).thenReturn(3);

        assertThat(service.processSubBatch(subBatch)).isEqualTo(3);
        assertThat(subBatch.getStatus()).isEqualTo(SubBatch.Status.COMPLETED);
        verify(studentRepository).markProcessed(org.mockito.ArgumentMatchers.eq(ids), any()); // one bulk call per chunk
    }

    @Test
    void countOutsideOneToMaxIsRejectedBeforeAnythingRuns() {
        assertThatThrownBy(() -> service.processStudentsInParallel(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.processStudentsInParallel(101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.triggerAsync(101)).isInstanceOf(IllegalArgumentException.class);
        verify(studentRepository, never()).count();
        assertThat(service.isRunning()).isFalse();
    }

    @Test
    void threadsOutsideOneToMaxAreRejectedBeforeAnythingRuns() {
        var zero = new StudentBatchService.RunOptions(0, false);
        var tooMany = new StudentBatchService.RunOptions(9, true);
        assertThatThrownBy(() -> service.processStudentsInParallel(10, zero)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.processStudentsInParallel(10, tooMany)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.triggerAsync(10, tooMany)).isInstanceOf(IllegalArgumentException.class);
        verify(studentRepository, never()).count();
        assertThat(service.isRunning()).isFalse();
    }

    @Test
    void defaultThreadSettingsComeFromProperties() {
        assertThat(service.defaultThreads()).isEqualTo(1);
        assertThat(service.maxThreads()).isEqualTo(8);
        assertThat(service.defaultVirtualThreads()).isFalse();
    }

    @Test
    void secondRunIsSkippedWhileOneIsInProgress() throws Exception {
        CountDownLatch inFirstRun = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(studentRepository.count()).thenAnswer(inv -> {
            inFirstRun.countDown();
            release.await(5, TimeUnit.SECONDS);
            throw new IllegalStateException("stop the first run here");
        });

        Thread first = new Thread(() -> {
            try {
                service.processStudentsInParallel();
            } catch (IllegalStateException expected) {
                // the mock ends the first run
            }
        });
        first.start();
        assertThat(inFirstRun.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(service.isRunning()).isTrue();
        assertThat(service.processStudentsInParallel()).isFalse();
        assertThat(service.triggerAsync()).isFalse();

        release.countDown();
        first.join(5000);
        assertThat(service.isRunning()).isFalse();
    }
}
