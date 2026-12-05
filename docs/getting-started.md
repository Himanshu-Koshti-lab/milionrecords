# Getting started

How to set up the database, build the app and run it.

## Prerequisites

- Java **21+** (it targets 21, and also builds on JDK 27). The Maven wrapper (`./mvnw`) downloads Maven.
- PostgreSQL (tested with 17). The tests don't need it: they run on H2.

## 1. The database

Create an empty database:

```sql
CREATE DATABASE millionrecord;
```

Or start a disposable one with Docker:

```bash
docker run -d --rm --name millionrecord-pg \
  -e POSTGRES_PASSWORD=change-me -e POSTGRES_DB=millionrecord \
  -p 5432:5432 postgres:17-alpine
```

The tables are created on the first start (`ddl-auto: update`). If your database isn't on
`localhost:5432/millionrecord`, set `DB_URL`, `DB_USERNAME` and `DB_PASSWORD` ([configuration](configuration.md#database)).

## 2. Build and run

```bash
./mvnw clean package                                     # builds and runs the tests (H2, about 15 s)
DB_PASSWORD=change-me java -jar target/millionRecord-*.jar
```

Or run `./mvnw spring-boot:run`. Open **http://localhost:8080/**.

The first run starts at once, with 100,000 students, and the scheduler then starts one every 60 minutes. Missing
students are generated on the first run.

## Fast manual testing

Turn off the scheduler and the simulated work, so runs take seconds and start only when you ask:

```bash
DB_PASSWORD=change-me java -jar target/millionRecord-*.jar \
  --batch.scheduler.enabled=false --batch.work-delay-ms=0
```

Then start a run from the dashboard or the [API](api.md).

*Next:* [dashboard.md](dashboard.md) · [how-it-works.md](how-it-works.md)
