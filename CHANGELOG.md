# Changelog

All notable changes, newest first. Each PR adds a row with `_this PR_` in the Commit column; it is replaced at
release time ([releasing](docs/development.md#releasing)).

| Date | Commit | Change |
|---|---|---|
| 2026-12-05 | _this PR_ | Docs reorganised: `Readme.md` → short `README.md` (what it is, 3 screenshots, how to run); the rest moved to `docs/` (getting started, dashboard, how it works, configuration, API, logs, development), one topic per page; change log and review fixes moved to this file |
| 2026-11-29 | _next_ | Version bumped to `1.2.1-SNAPSHOT` for development after the v1.2.0 release |
| 2026-11-29 | **v1.2.0** | Release (#10): threads chosen per run in the UI or with `?threads=` (1 to `batch.max-threads`, default `batch.threads`), optionally on virtual threads (`?virtualThreads=`, `batch.virtual-threads`), each run with its own worker pool and its threads recorded; stop a run with **Stop** / **Stop all** or `POST /stop-batch[?now=true]`, resumable by the next run for the same count; connection pool set to 10 (`DB_POOL_SIZE`); dashboard reorganised (Start a run panel, full width, larger text, two halves from 1700 px). Also `CLAUDE.md` for Claude Code sessions (#9) |
| 2026-11-29 | `6b3ecd1` | Version bumped to `1.1.1-SNAPSHOT` for development after the v1.1.0 release |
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

## Review fixes before 1.0.0

A review of the first version found these problems. All of them are fixed.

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
