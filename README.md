# Parallel Batch Monitor

**Process a large table in parallel, and watch it happen.** A Spring Boot demo that splits a `students` table into
sub-batches of 2,000, works through them on a thread pool (platform or virtual threads), and records each run in a
master batch. A built-in dashboard at `http://localhost:8080/` shows every run live.

- **Resumable.** A crashed or stopped run continues where it left off, and finished sub-batches aren't run again.
- **Chosen per run.** Pick the number of students (up to 2 million), the threads, and virtual threads, in the UI or
  through the API.
- **Stoppable.** *Stop* lets running sub-batches finish; *Stop all* interrupts them too.

![Batch Monitor while a run is in progress](docs/screenshots/dashboard-running.png)

| In progress (dark) | Finished, with history |
|---|---|
| ![Dark mode, run in progress](docs/screenshots/dashboard-running-dark.png) | ![Finished run with history](docs/screenshots/dashboard-complete.png) |

## Run it

Needs Java 21+ and Docker (or any PostgreSQL).

```bash
docker run -d --rm --name millionrecord-pg -e POSTGRES_PASSWORD=change-me \
  -e POSTGRES_DB=millionrecord -p 5432:5432 postgres:17-alpine
./mvnw clean package                                  # builds and runs the tests (H2, no database needed)
DB_PASSWORD=change-me java -jar target/millionRecord-*.jar
```

Open **http://localhost:8080/**. The first run starts right away with 100,000 students. Start more from the
**Start a run** panel, or with `curl -X POST 'localhost:8080/trigger-scheduler?count=250000&threads=20'`.

[Getting started](docs/getting-started.md) has more, including a quick setup for manual testing.

## Documentation

| | |
|---|---|
| [Getting started](docs/getting-started.md) | Database, build, run, fast manual testing |
| [Dashboard](docs/dashboard.md) | Every part of the monitoring UI |
| [How it works](docs/how-it-works.md) | The run flow, resume, stop, data model |
| [Configuration](docs/configuration.md) | Every setting |
| [API](docs/api.md) | Every endpoint, with examples |
| [Logs](docs/logs.md) | Reading the logs of a real run, and checking the database |
| [Development](docs/development.md) | Stack, code layout, tests, releasing |
| [CHANGELOG](CHANGELOG.md) | Releases and the review fixes |

All pages: **[docs/](docs/README.md)**
