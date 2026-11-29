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

    @Test
    void triggerReturns202WhenStartedAnd409WhenBusy() throws Exception {
        when(service.defaultStudentCount()).thenReturn(100_000);
        when(service.maxStudentCount()).thenReturn(2_000_000);
        when(service.triggerAsync(100_000)).thenReturn(true, false);

        mvc.perform(post("/trigger-scheduler")).andExpect(status().isAccepted());
        mvc.perform(post("/trigger-scheduler")).andExpect(status().isConflict());
    }

    @Test
    void triggerUsesTheGivenCountAndRejectsOutOfRange() throws Exception {
        when(service.defaultStudentCount()).thenReturn(100_000);
        when(service.maxStudentCount()).thenReturn(2_000_000);
        when(service.triggerAsync(2_000_000)).thenReturn(true);

        mvc.perform(post("/trigger-scheduler").param("count", "2000000"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").value("Batch processing triggered for 2,000,000 students."));
        mvc.perform(post("/trigger-scheduler").param("count", "2000001")).andExpect(status().isBadRequest());
        mvc.perform(post("/trigger-scheduler").param("count", "0")).andExpect(status().isBadRequest());
        mvc.perform(post("/trigger-scheduler").param("count", "abc")).andExpect(status().isBadRequest());
        verify(service, never()).triggerAsync(2_000_001);
        verify(service, never()).triggerAsync(0);
    }

    @Test
    void batchSettingsReportDefaultAndMaxCount() throws Exception {
        when(service.defaultStudentCount()).thenReturn(100_000);
        when(service.maxStudentCount()).thenReturn(2_000_000);

        mvc.perform(get("/batch-settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultStudentCount").value(100_000))
                .andExpect(jsonPath("$.maxStudentCount").value(2_000_000));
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
