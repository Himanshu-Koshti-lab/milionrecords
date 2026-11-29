# Million Records – Batch Processing Application

A Spring Boot application that shows how to process a large set of records in parallel.
It splits the records into chunks (sub-batches), tracks each run in a **master batch**,
and works through the chunks on a thread pool.

The demo data set is a `students` table, filled with generated records on the first run.

---

## Tech Stack

| Component        | Version / Detail                          |
|------------------|-------------------------------------------|
| Java             | **21** (`java.version` in `pom.xml`)      |
| Spring Boot      | 3.5.0                                     |
| Hibernate ORM    | 6.6.x (via Spring Data JPA)               |
| Database         | PostgreSQL (tested with 17)               |
| Build            | Maven Wrapper (`mvnw`, Maven 3.9.10)      |
| Other            | Lombok, Spring Boot Actuator              |

> **JDK note:** build with **JDK 21**. The Lombok version that Spring Boot 3.5.0 manages
> cannot run on very new JDKs. On JDK 27, compilation fails with
> `java.lang.ExceptionInInitializerError: com.sun.tools.javac.tree.EndPosTable`.

---

## How It Works

```
StudentBatchScheduler (single-thread scheduler, every 60 min, first run after 1 min)
        │
        ▼
StudentBatchService.processStudentsInParallel()
        │
        ├─ 1. If `students` is empty → generate & save 10,000 students
        ├─ 2. Load all students, split into chunks of 2,000  → 5 batches
        ├─ 3. Insert MasterBatch (status START)
        ├─ 4. Insert one SubBatch per chunk (status NOT_STARTED, holds its student IDs)
        ├─ 5. Update MasterBatch → IN_PROGRESS
        ├─ 6. Submit each chunk to a fixed pool of 5 threads (processBatch)
        │        └─ simulated work: 10 ms per student  (~20 s per 2,000-record chunk)
        ├─ 7. Wait for all futures, collect processed IDs
        └─ 8. MasterBatch → COMPLETE (or INTERRUPTED on error), set endTime
```

### Data Model

| Table             | Entity        | Key Columns                                                                 |
|-------------------|---------------|-----------------------------------------------------------------------------|
| `students`        | `Student`     | `id` (assigned, not generated), `name`, `dept_name`, `age`                  |
| `master_batches`  | `MasterBatch` | `master_id`, `start_time`, `end_time`, `status`, `student_id` (`bigint[]`)  |
| `sub_batch_table` | `SubBatch`    | `id`, `batch_number`, `master_batch_id`, `status`, `start_time`, `end_time`, `student_id` (`bigint[]`) |

**Status values**

- `MasterBatch.Status`: `START` → `IN_PROGRESS` → `COMPLETE` | `INTERRUPTED`
- `SubBatch.Status`: `NOT_STARTED`, `IN_PROGRESS`, `COMPLETED`, `FAILED`

Tables are created automatically (`spring.jpa.hibernate.ddl-auto: update`).

### Project Layout

```
src/main/java/com/million/data/
├── Application.java                     # Spring Boot entry point
├── entity/
│   ├── Student.java                     # + generateStudents(count) test-data generator
│   ├── MasterBatch.java
│   ├── SubBatch.java
│   └── repository/                      # Spring Data JPA repositories
└── service/
    ├── StudentBatchScheduler.java       # schedules the job
    └── StudentBatchService.java         # splitting, master/sub batch tracking, parallel processing
src/main/resources/application.yml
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

### 2. Configure the connection

`src/main/resources/application.yml`:

```yaml
spring:
  datasource:
    username: postgres
    password: your_secure_password
    url: jdbc:postgresql://localhost:5432/millionrecord
```

Any property can also be overridden on the command line, e.g.
`--spring.datasource.url=jdbc:postgresql://localhost:55432/millionrecord --server.port=18080`.

### 3. Build & run

```bash
chmod +x mvnw                      # the wrapper is committed without the execute bit
./mvnw clean package -DskipTests
java -jar target/millionRecord-0.0.1-SNAPSHOT.jar
```

or simply `./mvnw spring-boot:run`.

The first batch run starts **1 minute after startup**, then repeats every 60 minutes.

### 4. Actuator endpoints

| Endpoint                                   | Purpose                  |
|--------------------------------------------|--------------------------|
| `GET http://localhost:8080/actuator/health` | Application / DB health |
| `GET http://localhost:8080/actuator/beans`  | Spring bean listing     |

---

## Logs

The output below comes from a real run on 2026-11-29 (JDK 21.0.13, PostgreSQL 17, port 18080).
Startup and shutdown are shortened. `show-sql: true` also prints every SQL statement as
`Hibernate: ...`. Those lines are left out here (see [SQL log volume](#sql-log-volume)).

### Startup

```log
 :: Spring Boot ::                (v3.5.0)
INFO  [main] com.million.data.Application    : Starting Application v0.0.1-SNAPSHOT using Java 21.0.13.1
INFO  [main] .s.d.r.c.RepositoryConfigurationDelegate : Finished Spring Data repository scanning in 27 ms. Found 3 JPA repository interfaces.
INFO  [main] o.s.b.w.embedded.tomcat.TomcatWebServer  : Tomcat initialized with port 18080 (http)
INFO  [main] org.hibernate.Version            : HHH000412: Hibernate ORM core version 6.6.15.Final
INFO  [main] com.zaxxer.hikari.HikariDataSource : HikariPool-1 - Start completed.
WARN  [main] org.hibernate.orm.deprecation    : HHH90000025: PostgreSQLDialect does not need to be specified explicitly ...
INFO  [main] org.hibernate.orm.connections.pooling : HHH10001005: Database info: ... Database version: 17.12
WARN  [main] JpaBaseConfiguration$JpaWebConfiguration : spring.jpa.open-in-view is enabled by default ...
INFO  [main] o.s.b.a.e.web.EndpointLinksResolver : Exposing 2 endpoints beneath base path '/actuator'
INFO  [main] o.s.b.w.embedded.tomcat.TomcatWebServer : Tomcat started on port 18080 (http) with context path '/'
INFO  [main] com.million.data.Application    : Started Application in 2.777 seconds (process running for 3.025)
```

Schema created by Hibernate on first start:

```sql
create table students (id bigint not null, age integer not null, dept_name varchar(255), name varchar(255), primary key (id))
create table master_batches (master_id bigint generated by default as identity, end_time timestamp(6), start_time timestamp(6),
  status varchar(255) check (status in ('START','IN_PROGRESS','INTERRUPTED','COMPLETE')), student_id bigint array, primary key (master_id))
create table sub_batch_table (id bigint generated by default as identity, batch_number integer, end_time timestamp(6), master_batch_id bigint,
  start_time timestamp(6), status varchar(255) check (status in ('NOT_STARTED','IN_PROGRESS','COMPLETED','FAILED')), student_id bigint array, primary key (id))
```

### Batch run (first scheduled execution, ~1 min after startup)

```log
10:45:21.829 INFO [pool-3-thread-1] c.m.data.service.StudentBatchScheduler : Running scheduled student batch processing...
10:45:23.530 INFO [pool-3-thread-1] c.m.data.service.StudentBatchService   : batch creation done....5
10:45:23.557 INFO [pool-3-thread-1] c.m.data.service.StudentBatchService   : add master record in table... 1 with status START
10:45:23.644 INFO [pool-3-thread-1] c.m.data.service.StudentBatchService   : Delay between start and in_progress
10:45:23.663 INFO [pool-3-thread-1] c.m.data.service.StudentBatchService   : master update 1 with status IN_PROGRESS
10:45:23.664 INFO [pool-2-thread-1] c.m.data.service.StudentBatchService   : batch task processing.... started
10:45:23.664 INFO [pool-2-thread-2] c.m.data.service.StudentBatchService   : batch task processing.... started
10:45:23.664 INFO [pool-2-thread-3] c.m.data.service.StudentBatchService   : batch task processing.... started
10:45:23.665 INFO [pool-2-thread-5] c.m.data.service.StudentBatchService   : batch task processing.... started
10:45:23.665 INFO [pool-2-thread-4] c.m.data.service.StudentBatchService   : batch task processing.... started
10:45:43.970 INFO [pool-2-thread-4] c.m.data.service.StudentBatchService   : batch task processing.... completed
10:45:43.978 INFO [pool-2-thread-3] c.m.data.service.StudentBatchService   : batch task processing.... completed
10:45:43.980 INFO [pool-2-thread-1] c.m.data.service.StudentBatchService   : batch task processing.... completed
10:45:43.981 INFO [pool-2-thread-2] c.m.data.service.StudentBatchService   : batch task processing.... completed
10:45:44.011 INFO [pool-2-thread-5] c.m.data.service.StudentBatchService   : batch task processing.... completed
10:45:44.011 INFO [pool-3-thread-1] c.m.data.service.StudentBatchService   : master process completed....
10:45:44.079 INFO [pool-3-thread-1] c.m.data.service.StudentBatchService   : master process completed.... updated master
```

**How to read it**

- `pool-3-thread-1` is the scheduler thread that coordinates the run.
- `pool-2-thread-1..5` are the 5 worker threads, one per 2,000-record chunk.
- All 5 chunks run at the same time, and each takes ~20 s (2,000 × 10 ms simulated work).
  The parallel phase lasts **~20.3 s** for 10,000 records. Run one after another, it would take ~100 s.
- Seeding 10,000 students on the first run takes ~1.7 s (between `Running scheduled...` and `batch creation done`).

### Shutdown

```log
INFO [ionShutdownHook] o.s.b.w.e.tomcat.GracefulShutdown      : Commencing graceful shutdown. Waiting for active requests to complete
INFO [ionShutdownHook] c.m.data.service.StudentBatchScheduler : Student batch scheduler shut down.
INFO [ionShutdownHook] com.zaxxer.hikari.HikariDataSource     : HikariPool-1 - Shutdown completed.
```

### Database state after the run

```text
 master_id |  status  |       start_time        |        end_time         | ids
-----------+----------+-------------------------+-------------------------+-------
         1 | COMPLETE | 2026-11-29 10:45:23.530 | 2026-11-29 10:45:44.011 | 10000

 id | batch_number |   status    | start_time | end_time | ids  | master_batch_id
----+--------------+-------------+------------+----------+------+-----------------
  1 |            1 | NOT_STARTED |            |          | 2000 |               1
  ... (5 rows, all NOT_STARTED)
```

Queries to check a run:

```sql
SELECT master_id, status, start_time, end_time, cardinality(student_id) AS ids FROM master_batches;
SELECT id, batch_number, status, start_time, end_time, cardinality(student_id) AS ids, master_batch_id FROM sub_batch_table;
SELECT count(*) FROM students;
```

### SQL log volume

With `show-sql: true`, the first run writes **~20,000 SQL lines**:

| Count  | Statement                                                    |
|--------|--------------------------------------------------------------|
| 10,000 | `select ... from students where id=?`                        |
| 10,000 | `insert into students (...) values (?,?,?,?)`                |
| 5      | `insert into sub_batch_table ...`                            |
| 1 + 2  | `insert` / `update master_batches ...`                       |

The per-row `select` comes from `Student` using an assigned `@Id`. Because of it,
`saveAll()` calls `merge()`, which reads each row before inserting it.
For readable logs, set `spring.jpa.show-sql: false`, or log SQL through
`logging.level.org.hibernate.SQL: DEBUG` only when you need it.

---

## Review Notes / Known Issues

Found while reviewing and running the current `master` branch:

| # | Area | Issue | Suggestion |
|---|------|-------|------------|
| 1 | Sub-batch tracking | `SubBatch` rows are never updated. They stay `NOT_STARTED` with null `start_time`/`end_time`, even when the master run is `COMPLETE` (confirmed in the DB above). | Set `IN_PROGRESS`/`COMPLETED`/`FAILED` and timestamps inside `processBatch` (the `subbatch` branch works on this). |
| 2 | Scheduler | The comment says "first run immediately", but `initialDelay` is `1` minute. | Use `0` for the delay, or fix the comment. |
| 3 | Scheduler | Has both a field `@Autowired` and a constructor injection of the same bean. It starts the scheduler from the constructor and uses a `static` executor. | Use constructor injection only, plus `@Scheduled(fixedRate = …)` with `@EnableScheduling`, or start the scheduler in `@PostConstruct`. |
| 4 | Resource cleanup | The `ExecutorService` in `StudentBatchService` (5 threads) is never shut down. | Add a `@PreDestroy` that calls `executor.shutdown()`. |
| 5 | Scalability | `findAll()` runs twice and loads every student into memory. This will not scale to a *million* records. | Page or stream IDs (`Pageable` / `Stream<Student>` / keyset pagination). |
| 6 | Insert performance | Assigned IDs cause one `SELECT` per insert, and JDBC batching is off. | Use `hibernate.jdbc.batch_size` + `order_inserts`, or implement `Persistable#isNew`. |
| 7 | Storage | `master_batches.student_id` stores *all* processed IDs (10k now, 1M at target size) in one `bigint[]` value. | Store counts only, or use a join table. |
| 8 | Error handling | `InterruptedException` is swallowed in two places, so the thread's interrupt flag is lost. | Call `Thread.currentThread().interrupt()`. |
| 9 | Config | The DB password is hard-coded in `application.yml`. The explicit `PostgreSQLDialect` triggers a deprecation warning. | Use `${DB_PASSWORD}` env vars. Remove `database-platform`. |
| 10 | Security | Actuator exposes `beans`. | Expose only `health` (and `info`) outside dev. |
| 11 | Build | The README used to say Java 24, but `pom.xml` targets 21. Builds fail on JDK 27 (Lombok). `mvnw` has no execute bit. | Fixed in this README. Run `git update-index --chmod=+x mvnw`. |
| 12 | Tests | Only `contextLoads()`, and it needs a live PostgreSQL. | Add Testcontainers or H2 tests for the split/master/sub-batch logic. |
| 13 | Housekeeping | Unused imports (`StudentBatchScheduler`/`@Autowired` in `Application`, `PostConstruct`, `AllArgsConstructor`, `RequiredArgsConstructor` in the scheduler). There is also a stray `;` in `processStudentsInParallel`. | Remove them. |

---

## Branches

| Branch     | Description |
|------------|-------------|
| `master`   | Current baseline described in this README. |
| `subbatch` | Work in progress: splits the service into methods, retries failed master batches and their failed sub-batches, and adds REST endpoints in `DataProcessResource` (`POST /trigger-scheduler`, `GET /getMasterTable`, `GET /fetch-subBatchData`, `GET /getStudentById?id=`). Still uses `application.properties` instead of `application.yml`. |

---

## Change Log

Taken from the `master` git history:

| Date       | Commit    | Change |
|------------|-----------|--------|
| 2025-08-23 | `6b9f8f1` | README: setup section updated |
| 2025-08-05 | `7054038` | README added |
| 2025-08-05 | `bce6f4e` | Actuator endpoints (`health`, `beans`) exposed in `application.yml` |
| 2025-08-05 | `86f604d` | `spring-boot-starter-actuator` dependency added |
| 2025-08-05 | `c9b2146` | DataSource changed to `millionrecord` database |
| 2025-08-04 | `e05dedb` | Application name updated to `MillionRecords` |
| 2025-08-04 | `2c79c39` | `application.properties` migrated to `application.yml` |
| 2025-08-03 | `bcf3c76` | Package/artifact naming fix (`com.million.data`) |
| 2025-06-18 | `d07f422` | Initial commit: entities, repositories, scheduler, parallel batch service |
