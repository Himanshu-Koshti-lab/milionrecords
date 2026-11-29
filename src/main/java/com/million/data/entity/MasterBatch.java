package com.million.data.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "master_batches")
@Data                       // getters, setters, toString, equals & hashCode
@NoArgsConstructor          // no-args constructor (required by JPA)
@AllArgsConstructor         // all-args constructor
@Builder                    // convenient builder pattern
public class MasterBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long masterId;

    private LocalDateTime startTime;
    private LocalDateTime endTime;

    @Enumerated(EnumType.STRING)
    private Status status;

    /** How many times this batch has been run: 1 for the first run, +1 for each resume. */
    private Integer attempts;

    /** How many students this run was asked to process. Null for runs made before the count could be chosen. */
    private Integer requestedCount;

    /** Number of sub-batches created for this run. */
    private Integer totalSubBatches;

    /**
     * Number of students processed successfully. The IDs themselves live on the sub-batches;
     * storing every ID here would put up to a million values in one column.
     */
    private Long processedCount;

    // --------------------------------------------------------------------
    // Status values
    // --------------------------------------------------------------------
    public enum Status {
        START,          // just created, not yet running
        IN_PROGRESS,    // actively processing
        INTERRUPTED,    // stopped before finishing
        COMPLETE        // finished successfully
    }
}
