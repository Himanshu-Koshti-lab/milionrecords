# How it works

What happens during a run, step by step: generating students, splitting them into sub-batches, the worker threads,
resuming and stopping. Then the tables that record it. The settings named in `backticks` are in
[configuration.md](configuration.md#batch).

## A run, step by step

```
StudentBatchScheduler (@Scheduled: first run at startup, then every 60 min; runs never overlap)
        │
        ▼
StudentBatchService.processStudentsInParallel(count)
        │   count = `batch.student-count` (100,000) for scheduled runs, or what the UI / `?count=` asks for
        │
        ├─ 0. Reject a count outside 1..`batch.max-student-count` (2,000,000); skip if a run is
        │     already in progress (scheduler and manual trigger share one guard)
        ├─ 1. If fewer than `count` students exist → generate the missing ones after the highest
        │     ID, one chunk at a time
        │
        ├─ RESUME: latest master is not COMPLETE, has attempts left (`batch.max-attempts`) and was
        │     for the same count → reuse it (attempts + 1) and process only its NOT_STARTED /
        │     IN_PROGRESS / FAILED sub-batches; COMPLETED sub-batches are not run again
        │
        ├─ 2. Otherwise insert a new MasterBatch (status START, attempts 1, requestedCount = count)
        ├─ 3. Page through the first `count` student IDs (keyset pagination, IDs only) → one
        │     SubBatch per `batch.chunk-size` IDs (status NOT_STARTED)
        ├─ 4. MasterBatch → IN_PROGRESS
        ├─ 5. Submit each SubBatch to this run's workers (processSubBatch): `threads` at a time,
        │     on a fixed pool of platform threads, or one virtual thread per sub-batch limited by a
        │     semaphore (defaults: `batch.threads`, `batch.virtual-threads`)
        │        ├─ SubBatch → IN_PROGRESS + startTime
        │        ├─ simulated work: `batch.work-delay-ms` per student
        │        ├─ ONE bulk UPDATE students SET processed_at = now WHERE id IN (chunk)
        │        └─ SubBatch → COMPLETED (or FAILED) + endTime
        └─ 6. MasterBatch → COMPLETE (INTERRUPTED if any sub-batch failed),
              processedCount + endTime
```

## Threads

Each run creates its own worker pool and shuts it down at the end:

- **Platform threads:** a fixed pool of `threads` workers, named `batch-worker-N`.
- **Virtual threads:** one `batch-vworker-N` per sub-batch, with at most `threads` running at once (a semaphore).

The database pool has `DB_POOL_SIZE` connections (10). Threads beyond that wait for a connection, so more threads
don't always mean a faster run.

## Resume

The next run reuses the latest master, and reruns only its unfinished sub-batches, when **all** of these hold:

- the latest master isn't `COMPLETE`
- it has attempts left (`batch.max-attempts`)
- it asked for the same number of students

Otherwise a new master starts. Sub-batches that are `COMPLETED` are never run again. A resumed run uses its own
thread settings, not the old run's.

## Stop

`POST /stop-batch` (dashboard: **Stop**) lets the running sub-batches finish and starts no new ones. Waiting
sub-batches stay `NOT_STARTED`, student generation stops between chunks, and the master ends `INTERRUPTED`, so the
next run for the same count resumes it.

`POST /stop-batch?now=true` (dashboard: **Stop all**) also interrupts the running sub-batches. They are saved as
`FAILED` and redone on resume.

Only one run happens at a time: the scheduler and manual triggers share one guard.

## Data model

| Table             | Entity        | Key Columns                                                                 |
|-------------------|---------------|-----------------------------------------------------------------------------|
| `students`        | `Student`     | `id` (assigned, not generated), `name`, `dept_name`, `age`, `processed_at` (last time a batch processed the student) |
| `master_batches`  | `MasterBatch` | `master_id`, `start_time`, `end_time`, `status`, `attempts`, `total_sub_batches`, `processed_count` |
| `sub_batch_table` | `SubBatch`    | `id`, `batch_number`, `master_batch_id`, `status`, `start_time`, `end_time`, `student_id` (`bigint[]`) |

### Status values

- `MasterBatch.Status`: `START` → `IN_PROGRESS` → `COMPLETE` | `INTERRUPTED`
- `SubBatch.Status`: `NOT_STARTED` → `IN_PROGRESS` → `COMPLETED` | `FAILED`

Tables are created and updated automatically (`spring.jpa.hibernate.ddl-auto: update`), so new columns must be nullable
or have a default.

> **Upgrading an existing database:** `master_batches.student_id` is no longer used.
> `ddl-auto: update` adds the new columns but does not drop the old one.
> Drop it by hand if you like: `ALTER TABLE master_batches DROP COLUMN student_id;`

*See also:* [dashboard.md](dashboard.md) · [logs.md](logs.md) · [api.md](api.md)
