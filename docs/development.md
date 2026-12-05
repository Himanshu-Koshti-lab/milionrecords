# Development

The stack, how the code is laid out, the tests, and how to cut a release. Conventions for Claude Code sessions are
in [CLAUDE.md](../CLAUDE.md).

## Stack

| Component | Version |
|---|---|
| Java | **21+** (targets 21, also builds on JDK 27) |
| Spring Boot | 3.5.0 |
| Hibernate ORM | 6.6.x (through Spring Data JPA) |
| Database | PostgreSQL (tested with 17); H2 for the tests |
| Build | Maven Wrapper (`mvnw`, Maven 3.9.10) |
| Other | Lombok 1.18.48, Spring Boot Actuator |

## Project layout

```
src/main/java/com/million/data/
├── Application.java                     entry point (@EnableScheduling, @ConfigurationPropertiesScan)
├── config/BatchProperties.java          the batch.* settings, validated in the record constructor
├── resource/DataProcessResource.java    REST endpoints
├── entity/
│   ├── Student.java                     + generateStudents(firstId, count), the test-data generator
│   ├── MasterBatch.java, SubBatch.java
│   ├── SubBatchSummary.java             the sub-batch projection the dashboard polls (no IDs)
│   └── repository/                      Spring Data JPA repositories
└── service/
    ├── StudentBatchScheduler.java       schedules the job
    └── StudentBatchService.java         generation, sub-batches, resume, parallel processing, status tracking
src/main/resources/
├── application.yml
└── static/                              the dashboard (index.html, dashboard.js, dashboard.css)
src/test/java/...                        unit, web and H2 integration tests
```

## Tests

```bash
./mvnw test          # about 15 s; H2 in PostgreSQL mode, no database needed
```

| Test | Covers |
|---|---|
| `ApplicationTests` | The application context starts |
| `StudentBatchServiceTest` | Unit tests with mocks: success and interrupt paths |
| `StudentBatchServiceIntegrationTest` | End-to-end runs on H2 with small numbers (1,050 students, chunk 200), including resume |
| `StudentBatchThreadsIntegrationTest` | A run never has more sub-batches in flight than its threads, on platform and virtual threads; **Stop** and **Stop all** |
| `DataProcessResourceTest` | The REST endpoints (`@WebMvcTest`) |

For anything touching SQL or the schema, also run against PostgreSQL.

## Releasing

The steps are in [CLAUDE.md](../CLAUDE.md#release-process-used-for-v101-and-v110). In short:

1. A `release/vX.Y.Z` branch. Commit 1 sets the `pom.xml` version, and turns the `_this PR_` rows in
   [CHANGELOG.md](../CHANGELOG.md) into a release row.
2. Commit 2 bumps to the next `-SNAPSHOT`.
3. Tag commit 1, and merge with a **merge commit**, so the tag stays in `master`'s history.
4. Run `gh release create`, with the jar and its SHA-256.

## Branches

| Branch | What it is |
|---|---|
| `master` | The current code (the default branch) |
| `subbatch` | An earlier experiment. Its retry of failed batches and its REST endpoints are now on `master`. Don't merge it |
