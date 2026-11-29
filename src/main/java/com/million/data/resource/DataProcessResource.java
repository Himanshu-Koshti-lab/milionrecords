package com.million.data.resource;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.Student;
import com.million.data.entity.SubBatchSummary;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import com.million.data.service.StudentBatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class DataProcessResource {

    private final StudentBatchService studentBatchService;
    private final MasterBatchRepository masterBatchRepository;
    private final SubBatchRepository subBatchRepository;
    private final StudentRepository studentRepository;

    /**
     * Starts a batch run over {@code count} students in the background ({@code batch.student-count} if omitted).
     * 202 if started, 400 if the count is out of range, 409 if a run is already in progress.
     */
    @PostMapping("/trigger-scheduler")
    public ResponseEntity<Map<String, String>> triggerSchedulerManually(@RequestParam(required = false) Integer count) {
        int studentCount = count != null ? count : studentBatchService.defaultStudentCount();
        if (studentCount < 1 || studentCount > studentBatchService.maxStudentCount()) {
            return ResponseEntity.badRequest().body(Map.of("message", String.format(
                    "Student count must be between 1 and %,d.", studentBatchService.maxStudentCount())));
        }
        if (studentBatchService.triggerAsync(studentCount)) {
            return ResponseEntity.accepted().body(Map.of("message",
                    String.format("Batch processing triggered for %,d students.", studentCount)));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("message", "A batch run is already in progress."));
    }

    /** Student counts a run can ask for. Read once by the monitoring UI. */
    @GetMapping("/batch-settings")
    public Map<String, Integer> getBatchSettings() {
        return Map.of("defaultStudentCount", studentBatchService.defaultStudentCount(),
                "maxStudentCount", studentBatchService.maxStudentCount());
    }

    /** Whether a batch run is in progress right now. Polled by the monitoring UI. */
    @GetMapping("/batch-status")
    public Map<String, Boolean> getBatchStatus() {
        return Map.of("running", studentBatchService.isRunning());
    }

    /** All master batches, newest first. */
    @GetMapping("/getMasterTable")
    public List<MasterBatch> getMasterResponse() {
        return masterBatchRepository.findAllByOrderByMasterIdDesc();
    }

    /** Sub-batches of one master batch; defaults to the latest master. */
    @GetMapping("/fetch-subBatchData")
    public List<SubBatchSummary> getSubBatchData(@RequestParam(required = false) Long masterId) {
        Long id = masterId != null ? masterId
                : masterBatchRepository.findTopByOrderByMasterIdDesc().map(MasterBatch::getMasterId).orElse(null);
        return id == null ? List.of() : subBatchRepository.findSummariesByMasterId(id);
    }

    @GetMapping("/getStudentById")
    public ResponseEntity<Student> getStudentById(@RequestParam Long id) {
        return studentRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
