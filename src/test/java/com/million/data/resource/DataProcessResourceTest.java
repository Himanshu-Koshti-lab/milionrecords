package com.million.data.resource;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.Student;
import com.million.data.entity.SubBatch;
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
        when(service.triggerAsync()).thenReturn(true, false);

        mvc.perform(post("/trigger-scheduler")).andExpect(status().isAccepted());
        mvc.perform(post("/trigger-scheduler")).andExpect(status().isConflict());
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
        when(subBatchRepository.findByMasterId(7L)).thenReturn(List.of(SubBatch.builder()
                .id(1L).batchNumber(1).masterBatch_id(7L).status(SubBatch.Status.COMPLETED)
                .studentIds(List.of(1L, 2L, 3L)).build()));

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
