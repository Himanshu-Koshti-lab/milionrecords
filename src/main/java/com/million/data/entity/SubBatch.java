package com.million.data.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.List;

@Entity
@Table(name = "sub_batch_table")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Integer batchNumber;

    /** Not serialized to JSON: a sub-batch can hold thousands of IDs. See {@link #getStudentCount()}. */
    @JsonIgnore
    @Column(name = "student_id")
    private List<Long> studentIds;

    @Enumerated(EnumType.STRING)
    private Status status;

    private LocalDateTime startTime;
    private LocalDateTime endTime;


    private Long masterBatch_id;

    @JsonProperty
    public int getStudentCount() {
        return studentIds == null ? 0 : studentIds.size();
    }

    public enum Status {
        NOT_STARTED,
        IN_PROGRESS,
        COMPLETED,
        FAILED
    }
}
