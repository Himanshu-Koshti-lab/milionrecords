# Logs

How to read the app's logs, using a real run on 2026-11-29 (JDK 27, PostgreSQL 17, port 18080), and how to check a run in
the database. SQL logging is off by default. To see the statements, set `logging.level.org.hibernate.SQL=DEBUG`.


## Startup

```log
 :: Spring Boot ::                (v3.5.0)
INFO  [main] com.million.data.Application    : Starting Application v0.0.1-SNAPSHOT
INFO  [main] .s.d.r.c.RepositoryConfigurationDelegate : Found 3 JPA repository interfaces.
INFO  [main] org.hibernate.Version            : HHH000412: Hibernate ORM core version 6.6.15.Final
INFO  [main] com.zaxxer.hikari.HikariDataSource : HikariPool-1 - Start completed.
INFO  [main] o.s.b.a.e.web.EndpointLinksResolver : Exposing 2 endpoints beneath base path '/actuator'
INFO  [main] o.s.b.w.embedded.tomcat.TomcatWebServer : Tomcat started on port 18080 (http) with context path '/'
INFO  [main] com.million.data.Application    : Started Application in 3.199 seconds (process running for 3.473)
```

## Batch run (starts right after startup)

```log
10:55:52.068 INFO [   scheduling-1] c.m.data.service.StudentBatchScheduler : Running scheduled student batch processing...
10:55:52.530 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : seeded 10000 students
10:55:52.604 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : add master record in table... 1 with status START
10:55:52.762 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : batch creation done....5
10:55:52.841 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : master update 1 with status IN_PROGRESS
10:55:52.843 INFO [pool-2-thread-1] c.m.data.service.StudentBatchService   : batch task processing.... started (sub-batch 1)
10:55:52.844 INFO [pool-2-thread-2] c.m.data.service.StudentBatchService   : batch task processing.... started (sub-batch 2)
10:55:52.844 INFO [pool-2-thread-3] c.m.data.service.StudentBatchService   : batch task processing.... started (sub-batch 3)
10:55:52.845 INFO [pool-2-thread-4] c.m.data.service.StudentBatchService   : batch task processing.... started (sub-batch 4)
10:55:52.845 INFO [pool-2-thread-5] c.m.data.service.StudentBatchService   : batch task processing.... started (sub-batch 5)
10:56:13.282 INFO [pool-2-thread-2] c.m.data.service.StudentBatchService   : batch task processing.... completed (sub-batch 2)
10:56:13.282 INFO [pool-2-thread-3] c.m.data.service.StudentBatchService   : batch task processing.... completed (sub-batch 3)
10:56:13.285 INFO [pool-2-thread-5] c.m.data.service.StudentBatchService   : batch task processing.... completed (sub-batch 5)
10:56:13.292 INFO [pool-2-thread-1] c.m.data.service.StudentBatchService   : batch task processing.... completed (sub-batch 1)
10:56:13.294 INFO [pool-2-thread-4] c.m.data.service.StudentBatchService   : batch task processing.... completed (sub-batch 4)
10:56:13.326 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : master process completed.... 10000 students processed, status COMPLETE
10:56:13.334 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : master process completed.... updated master 1
```

**How to read it**

- `scheduling-1` is Spring's scheduler thread, which coordinates the run.
- `pool-2-thread-1..5` are the worker threads, one per sub-batch. The sub-batch number is in each line.
  Since threads are chosen per run, workers are named `batch-worker-N` (platform threads) or
  `batch-vworker-N` (virtual threads) instead; the sample above is from before that change.
- All 5 sub-batches run at the same time, and each takes ~20.4 s (2,000 × 10 ms simulated work).
  The parallel phase lasts **~20.5 s** for 10,000 records. Run one after another, it would take ~100 s.
- Seeding 10,000 students takes ~0.46 s, because the inserts are batched and there is no `SELECT` per row.
- If a sub-batch fails, you will see `sub-batch failed in master N` with the stack trace,
  and the master ends as `INTERRUPTED`.

## Resuming after a crash

This run was killed with `kill -9` while sub-batches 1–2 were `IN_PROGRESS` and 3–5 were `NOT_STARTED`.
On restart, the same master is resumed instead of a new one being created:

```log
11:17:27.682 INFO [   scheduling-1] c.m.data.service.StudentBatchScheduler : Running scheduled student batch processing...
11:17:27.823 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : resuming master 1 (attempt 2/3, was IN_PROGRESS): 5 unfinished sub-batches, 0 students already processed
11:17:27.860 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : master update 1 with status IN_PROGRESS
11:17:27.861 INFO [pool-2-thread-1] c.m.data.service.StudentBatchService   : batch task processing.... started (sub-batch 1)
   ...
11:17:48.291 INFO [pool-2-thread-1] c.m.data.service.StudentBatchService   : batch task processing.... completed (sub-batch 1)
11:17:48.366 INFO [   scheduling-1] c.m.data.service.StudentBatchService   : master process completed.... master 1: 10000 students processed, status COMPLETE
```

Other messages you may see:

| Log line | Meaning |
|----------|---------|
| `batch run skipped: another run is in progress` | The scheduler or `/trigger-scheduler` fired while a run was active |
| `master N gave up after 3 attempts (status INTERRUPTED); starting a new master` | `batch.max-attempts` was reached. The old master is left as it is. |
| `sub-batch failed in master N` + stack trace | A sub-batch failed. It is marked `FAILED`, the master ends `INTERRUPTED`, and the next run resumes it. |

## Shutdown

```log
INFO [ionShutdownHook] o.s.b.w.e.tomcat.GracefulShutdown  : Commencing graceful shutdown. Waiting for active requests to complete
INFO [ionShutdownHook] c.m.data.service.StudentBatchService : Student batch worker pool shut down.
INFO [ionShutdownHook] com.zaxxer.hikari.HikariDataSource : HikariPool-1 - Shutdown completed.
```

## Database state after the run

```text
 master_id |  status  |         start_time         |          end_time          | total_sub_batches | processed_count
-----------+----------+----------------------------+----------------------------+-------------------+-----------------
         1 | COMPLETE | 2026-11-29 10:55:52.530768 | 2026-11-29 10:56:13.327149 |                 5 |           10000

 id | batch_number |  status   |         start_time         |          end_time          | ids  | master_batch_id
----+--------------+-----------+----------------------------+----------------------------+------+-----------------
  1 |            1 | COMPLETED | 2026-11-29 10:55:52.844054 | 2026-11-29 10:56:13.292857 | 2000 |               1
  2 |            2 | COMPLETED | 2026-11-29 10:55:52.844703 | 2026-11-29 10:56:13.283341 | 2000 |               1
  ... (5 rows, all COMPLETED)
```

Queries to check a run:

```sql
SELECT master_id, status, start_time, end_time, total_sub_batches, processed_count FROM master_batches;
SELECT id, batch_number, status, start_time, end_time, cardinality(student_id) AS ids, master_batch_id FROM sub_batch_table;
SELECT count(*) AS students, count(processed_at) AS stamped, max(processed_at) AS last_processed FROM students;
```