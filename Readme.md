# Million Records – Batch Processing Application

A Spring Boot application that shows how to process a large set of records in parallel.
It splits the records into chunks (sub-batches), tracks each run in a **master batch**,
and works through the chunks on a thread pool.

The demo data set is a `students` table, filled with generated records on the first run.
A built-in **monitoring UI** at `http://localhost:8080/` shows runs as they happen.

![Batch Monitor while a run is in progress](docs/screenshots/dashboard-running.png)

---

## Tech Stack

| Component        | Version / Detail                          |
|------------------|-------------------------------------------|
| Java             | **21+** (targets 21; also builds on JDK 27) |
| Spring Boot      | 3.5.0                                     |
| Hibernate ORM    | 6.6.x (via Spring Data JPA)               |
| Database         | PostgreSQL (tested with 17); H2 for tests |
| Build            | Maven Wrapper (`mvnw`, Maven 3.9.10)      |
| Other            | Lombok 1.18.48, Spring Boot Actuator      |

---

## How It Works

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

### Data Model

| Table             | Entity        | Key Columns                                                                 |
|-------------------|---------------|-----------------------------------------------------------------------------|
| `students`        | `Student`     | `id` (assigned, not generated), `name`, `dept_name`, `age`, `processed_at` (last time a batch processed the student) |
| `master_batches`  | `MasterBatch` | `master_id`, `start_time`, `end_time`, `status`, `attempts`, `total_sub_batches`, `processed_count` |
| `sub_batch_table` | `SubBatch`    | `id`, `batch_number`, `master_batch_id`, `status`, `start_time`, `end_time`, `student_id` (`bigint[]`) |

**Status values**

- `MasterBatch.Status`: `START` → `IN_PROGRESS` → `COMPLETE` | `INTERRUPTED`
- `SubBatch.Status`: `NOT_STARTED` → `IN_PROGRESS` → `COMPLETED` | `FAILED`

Tables are created automatically (`spring.jpa.hibernate.ddl-auto: update`).

> **Upgrading an existing database:** `master_batches.student_id` is no longer used.
> `ddl-auto: update` adds the new columns but does not drop the old one.
> Drop it by hand if you like: `ALTER TABLE master_batches DROP COLUMN student_id;`

### Project Layout

```
src/main/java/com/million/data/
├── Application.java                     # entry point (@EnableScheduling, @ConfigurationPropertiesScan)
├── config/BatchProperties.java          # batch.* settings
├── resource/DataProcessResource.java    # REST endpoints
├── entity/
│   ├── Student.java                     # + generateStudents(firstId, count) test-data generator
│   ├── MasterBatch.java
│   ├── SubBatch.java
│   └── repository/                      # Spring Data JPA repositories
└── service/
    ├── StudentBatchScheduler.java       # schedules the job
    └── StudentBatchService.java         # seeding, sub-batch creation, resume, parallel processing, status tracking
src/main/resources/
├── application.yml
└── static/                              # monitoring UI (index.html, dashboard.js, dashboard.css)
src/test/java/...                        # context, integration (H2) and unit tests
```

---

## Setup

### 1. Create the database

```sql
CREATE DATABASE millionrecord;
```

Or start a disposable PostgreSQL with Docker:

```bash
docker run -d --rm --name millionrecord-pg \
  -e POSTGRES_PASSWORD=your_secure_password \
  -e POSTGRES_DB=millionrecord \
  -p 5432:5432 postgres:17-alpine
```

### 2. Configuration

Database settings come from environment variables, with local defaults:

| Env var       | Default                                            |
|---------------|----------------------------------------------------|
| `DB_URL`      | `jdbc:postgresql://localhost:5432/millionrecord`   |
| `DB_USERNAME` | `postgres`                                         |
| `DB_PASSWORD` | `your_secure_password`                             |
| `DB_POOL_SIZE` | `10` (database connections the app keeps open; threads beyond this wait for one) |
| `BATCH_VIRTUAL_THREADS` | `false` (sets `batch.virtual-threads`) |

Batch settings (`application.yml`, all can be overridden with `--batch.xxx=...`):

| Property                         | Default  | Meaning                                    |
|----------------------------------|----------|--------------------------------------------|
| `batch.student-count`            | `100000` | Students per run when no count is given (scheduled runs, and the UI's default). Missing students are generated |
| `batch.max-student-count`        | `2000000`| Largest count a run may ask for            |
| `batch.chunk-size`               | `2000`   | Students per sub-batch                     |
| `batch.threads`                  | `5`      | Sub-batches in parallel when a run does not choose (scheduled runs, the UI's default) |
| `batch.max-threads`              | `100`    | Most threads a run may ask for             |
| `batch.virtual-threads`          | `false`  | Use virtual threads when a run does not choose |
| `batch.work-delay-ms`            | `2`      | Simulated work per student                 |
| `batch.max-attempts`             | `3`      | Runs of a failed master (first + resumes) before a new master is started |
| `batch.scheduler.enabled`        | `true`   | Turn the scheduled job on or off           |
| `batch.scheduler.initial-delay`  | `PT0S`   | Delay before the first run                 |
| `batch.scheduler.fixed-rate`     | `PT60M`  | Interval between runs                      |

### 3. Build, test & run

```bash
./mvnw clean package          # runs the tests (H2, no database needed)
DB_PASSWORD=secret java -jar target/millionRecord-*.jar
```

or simply `./mvnw spring-boot:run`.

### 4. REST endpoints

| Endpoint | Response |
|----------|----------|
| `GET /batch-status` | `{"running": true \| false, "stopping": true \| false}` |
| `POST /stop-batch[?now=true]` | Stops the run in progress: no new sub-batches start, and the run ends as `INTERRUPTED`, so the next run for the same count resumes it. Without `now`, running sub-batches finish first; with `now=true` they are interrupted too (marked `FAILED`, redone on resume). **202**, or **409** `{"message":"No batch run is in progress."}` |
| `GET /batch-settings` | `{"defaultStudentCount": 100000, "maxStudentCount": 2000000, "defaultThreads": 5, "maxThreads": 100, "defaultVirtualThreads": false, "connectionPoolSize": 10}` |
| `POST /trigger-scheduler[?count=N][&threads=T][&virtualThreads=true\|false]` | Starts a run over the first `N` students (default `batch.student-count`) in the background, with `T` sub-batches in parallel (default `batch.threads`) on platform or virtual threads (default `batch.virtual-threads`). **202** `{"message":"Batch processing triggered for 100,000 students on 5 platform threads."}`, **400** if `N` is not 1 to `batch.max-student-count` or `T` is not 1 to `batch.max-threads`, or **409** if a run is already in progress |
| `GET /getMasterTable` | All master batches, newest first |
| `GET /fetch-subBatchData[?masterId=N]` | Sub-batches of master `N` (default: the latest master). Student IDs are left out; `studentCount` is returned instead |
| `GET /getStudentById?id=N` | One student, or **404** |

```bash
curl -X POST 'localhost:8080/trigger-scheduler?count=250000'
curl -X POST 'localhost:8080/trigger-scheduler?count=250000&threads=40&virtualThreads=true'
curl -X POST 'localhost:8080/stop-batch'            # finish running sub-batches, start no more
curl -X POST 'localhost:8080/stop-batch?now=true'   # interrupt running sub-batches too
curl localhost:8080/getMasterTable
# [{"masterId":1,"startTime":"2026-11-29T11:17:16.088","endTime":"2026-11-29T11:17:48.357","status":"COMPLETE",
#   "attempts":2,"requestedCount":10000,"threads":5,"virtualThreads":false,"totalSubBatches":5,"processedCount":10000}]
curl 'localhost:8080/fetch-subBatchData?masterId=1'
# [{"id":1,"batchNumber":1,"status":"COMPLETED","startTime":"...","endTime":"...","masterBatch_id":1,"studentCount":2000}, ...]
curl 'localhost:8080/getStudentById?id=42'
# {"id":42,"name":"Rohan 9117","deptName":"Electronics","age":26}
```

### 5. Monitoring UI

Open **http://localhost:8080/**. The page is plain HTML/JS served by Spring Boot, with no build step,
and it refreshes every 2 s.

| Part | Shows |
|------|-------|
| Layout | On screens 1700 px and wider, two halves: the selected run (header, tiles, progress, timeline) on the left; **Start a run**, **Run history** and **Sub-batches** on the right. On narrower screens the halves stack, run first. |
| Top bar | Whether a run is in progress (*Batch running*, *Stopping…*, *Idle*) and an auto-refresh switch |
| Start a run | A panel at the top of the page with a **Students** field (1 to 2,000,000, default 100,000), a **Threads** field (1 to 100, default 5) and a **Virtual threads** checkbox, each labelled above with its limit below; all three are remembered in the browser. Below Threads, the page shows the connection pool size and warns in amber when more threads are chosen than there are database connections. On the right: **Run batch now** (calls `POST /trigger-scheduler?count=N&threads=T&virtualThreads=…`; disabled while a run is active) and, while a run is active, **Stop** (running sub-batches finish, no new ones start) and **Stop all** (asks for confirmation, then interrupts running sub-batches too). A stopped run is resumed by the next run for the same count |
| Run header / history | The threads each run used, for example "20 virtual threads", in the run's subtitle and in a **Threads** column |
| Tiles | Students processed, sub-batches done (with running/failed/waiting counts), duration, and attempt number (attempt > 1 means the run was resumed) |
| Progress | Overall % of students, and one cell per sub-batch colored by status. Hover a cell for its details. Above 120 sub-batches the cells switch to a compact grid. |
| Sub-batch timeline | When each sub-batch started and ended. Bars that overlap ran in parallel. Above 60 sub-batches the rows shrink, without labels, so the whole run fits in one view. |
| Sub-batches / Run history | Tables of the selected run's sub-batches and of all runs. Click a past run to inspect it; click the latest one to follow live runs again. |

Statuses always appear as icon + label (✓ Completed, spinner In progress, ○ Waiting, ✕ Failed), never as color alone.
The page follows the system light/dark setting.

| In progress (dark) | Finished |
|---|---|
| ![Dark mode, run in progress](docs/screenshots/dashboard-running-dark.png) | ![Finished run with history](docs/screenshots/dashboard-complete.png) |

The screenshots come from a real run with `--batch.chunk-size=1000 --batch.threads=3`: 10 sub-batches, 3 at a time.

**Two halves at 1920 px:** run #2 on the left; on the right the run panel set to 20 virtual threads (with the warning that only 10 database connections exist), the run history and the sub-batches.

![Threads field, virtual threads and a run on 20 virtual threads](docs/screenshots/dashboard-virtual-threads.png)

**Stacked on a laptop (1366 px):** the run first, then the run panel and the tables at full width.

![Dashboard stacked at 1366 px](docs/screenshots/dashboard-laptop.png)
Run #1 in the history was killed mid-run and then resumed, which is why it shows 2 attempts.

### 6. Actuator endpoints

| Endpoint                                    | Purpose                  |
|---------------------------------------------|--------------------------|
| `GET http://localhost:8080/actuator/health` | Application / DB health  |
| `GET http://localhost:8080/actuator/info`   | Application info         |

---

## Logs

The output below comes from a real run on 2026-11-29 (JDK 27, PostgreSQL 17, port 18080).
SQL logging is off by default. To see the SQL statements, set `logging.level.org.hibernate.SQL=DEBUG`.

### Startup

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

### Batch run (starts right after startup)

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

### Resuming after a crash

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

### Shutdown

```log
INFO [ionShutdownHook] o.s.b.w.e.tomcat.GracefulShutdown  : Commencing graceful shutdown. Waiting for active requests to complete
INFO [ionShutdownHook] c.m.data.service.StudentBatchService : Student batch worker pool shut down.
INFO [ionShutdownHook] com.zaxxer.hikari.HikariDataSource : HikariPool-1 - Shutdown completed.
```

### Database state after the run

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

---

## Fixed Issues

A review of the first version found these problems. All of them are now fixed:

| # | Issue | Fix |
|---|-------|-----|
| 1 | `SubBatch` rows stayed `NOT_STARTED` with no timestamps | Each sub-batch now records `IN_PROGRESS` → `COMPLETED`/`FAILED` with start and end times. The master becomes `INTERRUPTED` if any sub-batch fails. |
| 2 | The first run waited 1 minute, although the comment said "immediately" | `@Scheduled` with a configurable `initial-delay` (default `PT0S`) |
| 3 | The scheduler mixed field and constructor injection, started from the constructor, and used a `static` executor | `@EnableScheduling` + `@Scheduled`, constructor injection only, can be turned off with `batch.scheduler.enabled` |
| 4 | The worker `ExecutorService` was never shut down | `@PreDestroy` shuts it down gracefully |
| 5 | `findAll()` loaded every student into memory, twice | `count()` checks for seeding. Sub-batches are built by keyset-paging over IDs only. Seeding is done in chunks. |
| 6 | A `SELECT` ran before every `INSERT`, and inserts were not batched | `Student` implements `Persistable`. Added `hibernate.jdbc.batch_size` and `order_inserts`. |
| 7 | `master_batches.student_id` stored every processed ID in one value | Replaced by `total_sub_batches` and `processed_count` |
| 8 | `InterruptedException` was swallowed | The interrupt flag is restored, and the sub-batch is marked `FAILED` |
| 9 | Hard-coded DB credentials, a dialect deprecation warning, and an `open-in-view` warning | `DB_URL`/`DB_USERNAME`/`DB_PASSWORD` env vars. Removed the explicit dialect. Set `open-in-view: false`. |
| 10 | Actuator exposed `beans` | Only `health` and `info` are exposed |
| 11 | Docs said Java 24. The build failed on JDK 27. `mvnw` was not executable. | Lombok 1.18.48, `mvnw` is executable, docs corrected |
| 12 | The only test needed a live PostgreSQL | Tests run on H2: context, an end-to-end batch run, and unit tests for the success and interrupt paths |
| 13 | Unused imports, a stray `;`, a commented-out example query | Removed |
| — | `show-sql` printed ~20,000 lines per run | `show-sql: false`. Use `logging.level.org.hibernate.SQL=DEBUG` when you need SQL. |

---

## Branches

| Branch     | Description |
|------------|-------------|
| `master`   | Current baseline described in this README. |
| `subbatch` | Earlier experiment. Its retry of failed batches and its REST endpoints are now on `master` (see the change log). Not meant to be merged. |

---

## Change Log

Taken from the `master` git history:

| Date       | Commit    | Change |
|------------|-----------|--------|
| 2026-11-29 | _this PR_ | Dashboard reorganised: run controls moved from the top bar into a **Start a run** panel (labelled fields, actions on the right); the top bar keeps the run status and auto-refresh. The page uses the full screen width, with larger, higher-contrast text and roomier tables; From 1700 px the page splits in two halves: the selected run (header, tiles, progress, timeline) on the left, and Start a run, Run history and Sub-batches on the right; below that the halves stack |
| 2026-11-29 | _this PR_ | Stop a run from the UI (**Stop**, **Stop all**) or `POST /stop-batch[?now=true]`; a stopped run ends `INTERRUPTED` and is resumed by the next run for the same count; `GET /batch-status` reports `stopping` |
| 2026-11-29 | _this PR_ | Threads chosen per run in the UI or with `?threads=` (1 to `batch.max-threads`, default `batch.threads`), optionally on virtual threads (`?virtualThreads=`, `batch.virtual-threads`); each run gets its own worker pool and records its threads; connection pool set to 10 (`DB_POOL_SIZE`) |
| 2026-11-29 | _this PR_ | `CLAUDE.md` added: context, conventions and release process for Claude Code sessions |
| 2026-11-29 | _next_ | Version bumped to `1.1.1-SNAPSHOT` for development after the v1.1.0 release |
| 2026-11-29 | **v1.1.0** | Release (#7): student count per run chosen in the UI or with `?count=` (1 to 2M, default 100K); missing students are generated; `batch.seed-count` replaced by `batch.student-count` / `batch.max-student-count`; sub-batch endpoint no longer loads student IDs; dense timeline for many sub-batches |
| 2026-11-29 | `8bea864` | Version bumped to `1.0.2-SNAPSHOT` for development after the v1.0.1 release |
| 2026-11-29 | **v1.0.1** | Release: `students.processed_at` set with one bulk UPDATE per sub-batch; default `batch.work-delay-ms` 10 → 2 |
| 2026-11-29 | `9c51782` | Version bumped to `1.0.1-SNAPSHOT` for development after the v1.0.0 release |
| 2026-11-29 | **v1.0.0** | Release: monitoring UI at `/`, `GET /batch-status` (#3) |
| 2026-11-29 | `8b73a86` | Resume failed/crashed master batches (`batch.max-attempts`), single-run guard, REST endpoints ported from `subbatch` |
| 2026-11-29 | `eae75e2` | Fix known issues: sub-batch status tracking, scheduler, executor shutdown, paging, batched inserts, config via env vars, H2 tests, unused code removed |
| 2026-11-29 | `4ae7183` | README: setup, run logs, review notes, change log |
| 2025-08-23 | `6b9f8f1` | README: setup section updated |
| 2025-08-05 | `7054038` | README added |
| 2025-08-05 | `bce6f4e` | Actuator endpoints (`health`, `beans`) exposed in `application.yml` |
| 2025-08-05 | `86f604d` | `spring-boot-starter-actuator` dependency added |
| 2025-08-05 | `c9b2146` | DataSource changed to `millionrecord` database |
| 2025-08-04 | `e05dedb` | Application name updated to `MillionRecords` |
| 2025-08-04 | `2c79c39` | `application.properties` migrated to `application.yml` |
| 2025-08-03 | `bcf3c76` | Package/artifact naming fix (`com.million.data`) |
| 2025-06-18 | `d07f422` | Initial commit: entities, repositories, scheduler, parallel batch service |
