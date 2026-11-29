package com.million.data.resource;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.Student;
import com.million.data.entity.SubBatch;
import com.million.data.entity.SubBatchSummary;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import com.million.data.service.StudentBatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DataProcessResource.class)
class DataProcessResourceTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private StudentBatchService service;
    @MockitoBean
    private MasterBatchRepository masterBatchRepository;
    @MockitoBean
    private SubBatchRepository subBatchRepository;
    @MockitoBean
    private StudentRepository studentRepository;

    private void defaults() {
        when(service.defaultStudentCount()).thenReturn(100_000);
        when(service.maxStudentCount()).thenReturn(2_000_000);
        when(service.defaultThreads()).thenReturn(5);
        when(service.maxThreads()).thenReturn(100);
        when(service.defaultVirtualThreads()).thenReturn(false);
    }

    private static StudentBatchService.RunOptions opts(int threads, boolean virtual) {
        return new StudentBatchService.RunOptions(threads, virtual);
    }

    @Test
    void triggerReturns202WhenStartedAnd409WhenBusy() throws Exception {
        defaults();
        when(service.triggerAsync(100_000, opts(5, false))).thenReturn(true, false);

        mvc.perform(post("/trigger-scheduler")).andExpect(status().isAccepted());
        mvc.perform(post("/trigger-scheduler")).andExpect(status().isConflict());
    }

    @Test
    void triggerUsesTheGivenCountAndRejectsOutOfRange() throws Exception {
        defaults();
        when(service.triggerAsync(2_000_000, opts(5, false))).thenReturn(true);

        mvc.perform(post("/trigger-scheduler").param("count", "2000000"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").value("Batch processing triggered for 2,000,000 students on 5 platform threads."));
        mvc.perform(post("/trigger-scheduler").param("count", "2000001")).andExpect(status().isBadRequest());
        mvc.perform(post("/trigger-scheduler").param("count", "0")).andExpect(status().isBadRequest());
        mvc.perform(post("/trigger-scheduler").param("count", "abc")).andExpect(status().isBadRequest());
        verify(service, never()).triggerAsync(org.mockito.ArgumentMatchers.eq(2_000_001), any());
        verify(service, never()).triggerAsync(org.mockito.ArgumentMatchers.eq(0), any());
    }

    @Test
    void triggerPassesThreadsAndVirtualAndRejectsOutOfRangeThreads() throws Exception {
        defaults();
        when(service.triggerAsync(1_000, opts(40, true))).thenReturn(true);

        mvc.perform(post("/trigger-scheduler").param("count", "1000").param("threads", "40").param("virtualThreads", "true"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").value("Batch processing triggered for 1,000 students on 40 virtual threads."));
        verify(service).triggerAsync(1_000, opts(40, true));

        mvc.perform(post("/trigger-scheduler").param("threads", "0")).andExpect(status().isBadRequest());
        mvc.perform(post("/trigger-scheduler").param("threads", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Threads must be between 1 and 100."));
        mvc.perform(post("/trigger-scheduler").param("threads", "x")).andExpect(status().isBadRequest());
        verify(service, never()).triggerAsync(anyInt(), org.mockito.ArgumentMatchers.argThat(o -> o.threads() < 1 || o.threads() > 100));
    }

    @Test
    void batchSettingsReportCountsThreadsAndPoolSize() throws Exception {
        defaults();

        mvc.perform(get("/batch-settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultStudentCount").value(100_000))
                .andExpect(jsonPath("$.maxStudentCount").value(2_000_000))
                .andExpect(jsonPath("$.defaultThreads").value(5))
                .andExpect(jsonPath("$.maxThreads").value(100))
                .andExpect(jsonPath("$.defaultVirtualThreads").value(false))
                .andExpect(jsonPath("$.connectionPoolSize").value(10));
    }

    @Test
    void stopReturns202WhenARunIsStoppedAnd409WhenNothingRuns() throws Exception {
        when(service.stop(false)).thenReturn(true, false);
        when(service.stop(true)).thenReturn(true);

        mvc.perform(post("/stop-batch"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").value("Stopping: running sub-batches finish, no new ones start."));
        mvc.perform(post("/stop-batch")).andExpect(status().isConflict());
        mvc.perform(post("/stop-batch").param("now", "true"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").value("Stopping all: running sub-batches are interrupted and no new ones start."));
        verify(service).stop(true);
    }

    @Test
    void batchStatusReportsStopping() throws Exception {
        when(service.isRunning()).thenReturn(true);
        when(service.isStopping()).thenReturn(true);

        mvc.perform(get("/batch-status"))
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.stopping").value(true));
    }

    @Test
    void batchStatusReportsRunningFlag() throws Exception {
        when(service.isRunning()).thenReturn(true);

        mvc.perform(get("/batch-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true));
    }

    @Test
    void subBatchesDefaultToLatestMasterAndHideStudentIds() throws Exception {
        MasterBatch latest = MasterBatch.builder().masterId(7L).status(MasterBatch.Status.COMPLETE).build();
        when(masterBatchRepository.findTopByOrderByMasterIdDesc()).thenReturn(Optional.of(latest));
        when(subBatchRepository.findSummariesByMasterId(7L)).thenReturn(List.of(
                new SubBatchSummary(1L, 1, SubBatch.Status.COMPLETED, null, null, 7L, 3)));

        mvc.perform(get("/fetch-subBatchData"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].studentCount").value(3))
                .andExpect(jsonPath("$[0].studentIds").doesNotExist());
    }

    @Test
    void getStudentByIdReturns404WhenMissing() throws Exception {
        when(studentRepository.findById(1L)).thenReturn(Optional.of(new Student(1L, "Dev 1234", "Civil", 20)));
        when(studentRepository.findById(2L)).thenReturn(Optional.empty());

        mvc.perform(get("/getStudentById").param("id", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Dev 1234"))
                .andExpect(jsonPath("$.new").doesNotExist());
        mvc.perform(get("/getStudentById").param("id", "2")).andExpect(status().isNotFound());
    }
}
