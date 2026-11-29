package com.million.data.resource;

import com.million.data.entity.MasterBatch;
import com.million.data.entity.Student;
import com.million.data.entity.SubBatchSummary;
import com.million.data.entity.repository.MasterBatchRepository;
import com.million.data.entity.repository.StudentRepository;
import com.million.data.entity.repository.SubBatchRepository;
import com.million.data.service.StudentBatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class DataProcessResource {

    private final StudentBatchService studentBatchService;
    private final MasterBatchRepository masterBatchRepository;
    private final SubBatchRepository subBatchRepository;
    private final StudentRepository studentRepository;

    /** Database connections the app may hold at once; shown next to the threads field. */
    @Value("${spring.datasource.hikari.maximum-pool-size:10}")
    private int connectionPoolSize;

    /**
     * Starts a batch run over {@code count} students in the background ({@code batch.student-count} if omitted),
     * with {@code threads} sub-batches in parallel ({@code batch.threads} if omitted) on platform or virtual
     * threads ({@code batch.virtual-threads} if omitted).
     * 202 if started, 400 if the count or threads are out of range, 409 if a run is already in progress.
     */
    @PostMapping("/trigger-scheduler")
    public ResponseEntity<Map<String, String>> triggerSchedulerManually(
            @RequestParam(required = false) Integer count,
            @RequestParam(required = false) Integer threads,
            @RequestParam(required = false) Boolean virtualThreads) {
        int studentCount = count != null ? count : studentBatchService.defaultStudentCount();
        if (studentCount < 1 || studentCount > studentBatchService.maxStudentCount()) {
            return ResponseEntity.badRequest().body(Map.of("message", String.format(
                    "Student count must be between 1 and %,d.", studentBatchService.maxStudentCount())));
        }
        int threadCount = threads != null ? threads : studentBatchService.defaultThreads();
        if (threadCount < 1 || threadCount > studentBatchService.maxThreads()) {
            return ResponseEntity.badRequest().body(Map.of("message", String.format(
                    "Threads must be between 1 and %d.", studentBatchService.maxThreads())));
        }
        boolean virtual = virtualThreads != null ? virtualThreads : studentBatchService.defaultVirtualThreads();
        if (studentBatchService.triggerAsync(studentCount, new StudentBatchService.RunOptions(threadCount, virtual))) {
            return ResponseEntity.accepted().body(Map.of("message", String.format(
                    "Batch processing triggered for %,d students on %d %s thread%s.", studentCount, threadCount,
                    virtual ? "virtual" : "platform", threadCount == 1 ? "" : "s")));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("message", "A batch run is already in progress."));
    }

    /** What a run can ask for (students, threads) and the connection pool size. Read once by the monitoring UI. */
    @GetMapping("/batch-settings")
    public Map<String, Object> getBatchSettings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defaultStudentCount", studentBatchService.defaultStudentCount());
        out.put("maxStudentCount", studentBatchService.maxStudentCount());
        out.put("defaultThreads", studentBatchService.defaultThreads());
        out.put("maxThreads", studentBatchService.maxThreads());
        out.put("defaultVirtualThreads", studentBatchService.defaultVirtualThreads());
        out.put("connectionPoolSize", connectionPoolSize);
        return out;
    }

    /**
     * Stops the run in progress: no new sub-batches start and the run ends as INTERRUPTED, so the next run for the
     * same count resumes it. With {@code now=true} the sub-batches already running are interrupted as well;
     * otherwise they finish first. 202 if a run was told to stop, 409 if nothing is running.
     */
    @PostMapping("/stop-batch")
    public ResponseEntity<Map<String, String>> stopBatch(@RequestParam(defaultValue = "false") boolean now) {
        if (studentBatchService.stop(now)) {
            return ResponseEntity.accepted().body(Map.of("message", now
                    ? "Stopping all: running sub-batches are interrupted and no new ones start."
                    : "Stopping: running sub-batches finish, no new ones start."));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "No batch run is in progress."));
    }

    /** Whether a batch run is in progress right now, and whether it is stopping. Polled by the monitoring UI. */
    @GetMapping("/batch-status")
    public Map<String, Boolean> getBatchStatus() {
        return Map.of("running", studentBatchService.isRunning(), "stopping", studentBatchService.isStopping());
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
