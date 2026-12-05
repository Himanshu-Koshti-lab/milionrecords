# CLAUDE.md

Context for Claude Code sessions in this repo. The user documentation is `README.md` (short: what it is, screenshots,
how to run) plus one page per topic in `docs/` (index: `docs/README.md`); the change log is `CHANGELOG.md`. This file
covers what you need to work here and the conventions and lessons from earlier sessions.

## What this is

A Spring Boot 3.5 / Java 21+ demo that processes a large `students` table in parallel:
- A **master batch** (`master_batches`) records each run.
- The students are split into **sub-batches** (`sub_batch_table`, 2,000 student IDs each, stored as an array column).
- A thread pool works through the sub-batches.
- A plain HTML/JS dashboard at `http://localhost:8080/` shows runs live. It polls every 2 s and has no build step.

Key files (all under `src/main/`):
- `java/com/million/data/service/StudentBatchService.java`: the core of the app. Student generation, sub-batch
  creation, resume logic, parallel processing, status tracking.
- `java/com/million/data/service/StudentBatchScheduler.java`: `@Scheduled`. First run at startup, then every 60 min.
- `java/com/million/data/resource/DataProcessResource.java`: all REST endpoints.
- `java/com/million/data/config/BatchProperties.java`: the `batch.*` settings, validated in the record constructor.
- `java/com/million/data/entity/SubBatchSummary.java`: the sub-batch projection the dashboard polls (no IDs).
- `resources/static/{index.html,dashboard.js,dashboard.css}`: the dashboard.
- `resources/application.yml`: defaults. DB credentials come from env vars `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`.

## Commands

```bash
./mvnw clean package          # build + all tests (H2, ~15 s); jar in target/millionRecord-<version>.jar
./mvnw test                   # tests only
java -jar target/millionRecord-*.jar --batch.scheduler.enabled=false --batch.work-delay-ms=0   # fast manual testing
```

- Tests run on in-memory H2 in `MODE=PostgreSQL`. They don't need a database.
- A manual run needs PostgreSQL. Locally there may be a Docker container named `millionrecord-pg`; check
  `docker ps` for its host port.
- Pass the DB password through the environment, read from the container
  (`docker inspect millionrecord-pg --format '{{range .Config.Env}}{{println .}}{{end}}'`).
  Never write it into files, commands you echo, or commit messages.

## Current behaviour (as of v1.2.0)

- A run processes the **first N students by ID**.
  - N defaults to `batch.student-count` (100000) and can be at most `batch.max-student-count` (2000000).
  - Set N with `POST /trigger-scheduler?count=N` or with the dashboard's **Students** field.
  - An out-of-range count returns 400; a trigger during a running run returns 409.
- If fewer than N students exist, the missing ones are generated after the highest ID, in chunks.
- **Resume:** the next run reuses the latest master and reruns only its unfinished sub-batches when all of these hold:
  - the latest master is not `COMPLETE`,
  - it has attempts left (`batch.max-attempts`),
  - it asked for the same count (`requestedCount`).

  Otherwise a new master starts.
- **Threads per run:** `POST /trigger-scheduler?threads=T&virtualThreads=…` or the dashboard's **Threads** field
  and **Virtual threads** checkbox (1 to `batch.max-threads`, default `batch.threads` / `batch.virtual-threads`).
  - Each run creates its own worker pool (`StudentBatchService.newWorkers`) and shuts it down at the end.
    Platform: a fixed pool named `batch-worker-N`. Virtual: one `batch-vworker-N` per sub-batch, limited to
    `T` at once by a `Semaphore`. Out-of-range threads return 400 / throw `IllegalArgumentException`.
  - The master records `threads` and `virtualThreads` (nullable; old masters have `null`). A resume uses the
    resuming run's threads.
  - The Hikari pool is 10 connections (`DB_POOL_SIZE`). Threads beyond that wait for a connection; the UI warns.
- **Stop:** `POST /stop-batch[?now=true]` or the dashboard's **Stop** / **Stop all** call `StudentBatchService.stop(now)`.
  - It sets `stopRequested`: queued sub-batches return 0 without running (left `NOT_STARTED`), seeding stops
    between chunks, and the master ends `INTERRUPTED`, so the next run for the same count resumes it.
  - `now` also calls `cancelAll`: `shutdownNow()` interrupts running sub-batches (saved as `FAILED`), and the
    queued tasks it returns are **cancelled**. Without that their futures never complete and the run hangs;
    a test fails if it is removed.
  - `processSubBatch` clears the interrupt flag while saving the sub-batch's final status, then restores it:
    an interrupted thread cannot borrow a pooled connection.
- One run at a time: the scheduler and manual triggers share an `AtomicBoolean` guard.
- Each sub-batch stamps `students.processed_at` with **one bulk UPDATE**, not one write per student.
- `GET /batch-settings` returns `{defaultStudentCount, maxStudentCount, defaultThreads, maxThreads, defaultVirtualThreads,
  connectionPoolSize}`. The dashboard reads it once at load.
- Schema changes rely on `ddl-auto: update`. New columns must be nullable or have a default, and existing
  rows can hold `null` (old masters have no `requestedCount`).

## Design rules learned the hard way

- **Never load `SubBatch` entities for polling or listing.** Each one holds up to 2,000 IDs, and a 2M run has
  1,000 of them. Use `SubBatchRepository.findSummariesByMasterId` (HQL `array_length(s.studentIds)`, which works
  on H2 and PostgreSQL). For native SQL on the array, `cardinality(student_id)` works on both.
- Never `findAll()` students. Page with keyset pagination over IDs only (`StudentRepository.findIdsAfter`).
- `Student` has application-assigned IDs and implements `Persistable` with a transient `newEntity` flag, so
  `saveAll` inserts in batches without a SELECT per row. Keep that when touching the entity.
- The dashboard must stay usable at 1,000 sub-batches. The progress grid switches to dense mode above 120
  cells, and the timeline drops row labels and fits one view above 60 rows.
- Validate user input on both sides: the dashboard checks the count, and so do the resource (400) and the
  service (`IllegalArgumentException`).

## Tests

- `StudentBatchServiceTest`: unit tests with mocks, built as
  `new BatchProperties(studentCount, maxStudentCount, chunkSize, threads, workDelayMs, maxAttempts, maxThreads, virtualThreads)`.
  Update the call if the record changes.
- `StudentBatchThreadsIntegrationTest`: H2 runs with `work-delay-ms=1`, so sub-batches overlap. It checks from the
  sub-batch start/end times that a run never has more sub-batches in flight than its threads, for platform and
  virtual threads. It also covers **Stop** (running sub-batches finish, the next run resumes) and **Stop all** on
  platform and virtual threads (the run must end, interrupted sub-batches are `FAILED`, the next run resumes).
- `StudentBatchServiceIntegrationTest`: H2 with small numbers (1,050 students, chunk 200).
  - `@BeforeEach` clears batches **and students**, because tests that change the count must not leak into others.
- `DataProcessResourceTest`: `@WebMvcTest` with mocked repositories and service.
- Add tests for every behaviour change. The count has grown from 12 to 32.

## Verifying changes for real

- For anything touching SQL or the schema, run against PostgreSQL, not only H2. Use
  `logging.level.org.hibernate.SQL=DEBUG` to count statements.
- For UI changes, use headless Chromium: `chromium --headless=new --screenshot=... --window-size=1400,1000
  --virtual-time-budget=4000 http://localhost:8080/`.
  - To click and type, drive it over the DevTools protocol with Node's built-in `WebSocket`.
    Playwright and Puppeteer are not installed.
  - Keep such scripts and screenshots in the session scratchpad, not the repo.
- Stop a background app by its PID or task id. **Don't** use `pkill -f millionRecord...`: the pattern matches
  the shell running the command and kills it.

## Git and PR workflow

- Never commit to `master`. Use a branch per change (`feature/...`, `fix/...`, `chore/...`, `release/vX.Y.Z`),
  then open a PR with `gh pr create`.
- **The user merges PRs; Claude does not.** After the user says "merged":
  1. Run `git switch master && git pull`.
  2. Delete the local branch.
  3. Confirm the merge with `gh pr view N`.
- Every PR updates the table in `CHANGELOG.md`. Add a row with `_this PR_` in the Commit column; it is replaced
  at release time.
- Also update the matching `docs/` page when behaviour changes: `how-it-works.md` (flow diagram), `configuration.md`
  (settings; the only list of them), `api.md` (endpoints; the only list of them), `dashboard.md` (UI). Retake
  screenshots in `docs/screenshots/` when the UI changes.
- Commit messages: an imperative subject, a bullet body, and the trailer
  `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` (or the attribution the session specifies).
- PR descriptions have `## Summary`, `## Test plan` (checkboxes with real results), and the footer
  `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.

## Release process (used for v1.0.1 and v1.1.0)

1. Choose the version. Use a minor bump for features or config changes, a patch bump for fixes.
2. On `master`, create a branch: `git switch -c release/vX.Y.Z`.
3. **Commit 1, "Release vX.Y.Z":**
   - Set `pom.xml` `<version>` to `X.Y.Z` (line 13; the pom must match the tag).
   - In `CHANGELOG.md`, turn the `_this PR_` row(s) into `**vX.Y.Z** | Release (#PR): ...`.
4. Run `./mvnw clean package`. All tests must pass. Note the jar's `sha256sum`.
5. **Commit 2, "Bump version to X.Y.(Z+1)-SNAPSHOT after vX.Y.Z release":**
   - Update the pom.
   - Add a `_next_` row to `CHANGELOG.md`. The previous `_next_` row gets its real short hash.
6. Push the branch, then tag **commit 1** and push the tag:
   `git tag -a vX.Y.Z <commit1> -m "..." && git push origin vX.Y.Z`.
7. Open a PR "Release vX.Y.Z". Ask the user to merge it with a **merge commit** (not squash or rebase), so the
   tagged commit stays in `master` history.
8. Publish the release:
   `gh release create vX.Y.Z --verify-tag --latest -t "vX.Y.Z: <headline>" -F notes.md <jar> [screenshots]`.
   - Upload the jar from a copy, because `target/` gets rebuilt.
   - Notes follow the earlier releases: an intro, `## Highlights` with emoji subsections and PR numbers,
     `## Run it`, `## Assets` (jar + SHA-256), `## Upgrade notes`, and
     `**Full changelog:** .../compare/vPREV...vX.Y.Z`.
9. After the user merges, check the tag is in `master` history:
   `git merge-base --is-ancestor vX.Y.Z master`.

`v1.0.0` is a special case: it was tagged at `b633a73` while the pom still said `0.0.1-SNAPSHOT`, so its jar
was renamed by hand. Later releases don't have this problem.

## History so far

| Version | What |
|---------|------|
| v1.0.0 | Known issues fixed (#1); resume after failure and REST endpoints (#2); monitoring UI (#3) |
| v1.0.1 | `students.processed_at` with one bulk UPDATE per sub-batch; `work-delay-ms` 10 → 2 (#5) |
| v1.1.0 | Student count per run from the UI or `?count=` (1 to 2M, default 100K); `batch.seed-count` replaced by `batch.student-count` and `batch.max-student-count`; sub-batch polling without loading IDs (#7) |
| v1.2.0 | Threads per run (`?threads=`, UI) optionally on virtual threads; stop / stop-all (`/stop-batch`); connection pool 10; dashboard reorganised into two halves at full width (#10); `CLAUDE.md` (#9) |

`master` is on `1.2.1-SNAPSHOT` once #10 is merged. The `subbatch` branch is an old experiment; don't merge it.
