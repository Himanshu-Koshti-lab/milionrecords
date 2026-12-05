# Configuration

Every setting the app reads. This is the **only** list of them; the other pages link here. The defaults are in
`src/main/resources/application.yml`. Override a `batch.*` setting with `--batch.xxx=...` on the command line, or with
an environment variable (`BATCH_THREADS=20`).

## Database

| Env var | Default | What it sets |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/millionrecord` | JDBC URL |
| `DB_USERNAME` | `postgres` | Login |
| `DB_PASSWORD` | `your_secure_password` (placeholder) | Password. Pass it through the environment; never write it in a file |
| `DB_POOL_SIZE` | `10` | Connections the app keeps open. Threads beyond this wait for one |

## Batch

| Property | Default | What it sets |
|---|---|---|
| `batch.student-count` | `100000` | Students per run when no count is given (scheduled runs, and the dashboard's default). Missing students are generated |
| `batch.max-student-count` | `2000000` | The largest count a run may ask for |
| `batch.chunk-size` | `2000` | Students per sub-batch |
| `batch.threads` | `5` | Sub-batches in parallel when a run doesn't choose |
| `batch.max-threads` | `100` | The most threads a run may ask for |
| `batch.virtual-threads` | `false` | Use virtual threads when a run doesn't choose (env var `BATCH_VIRTUAL_THREADS`) |
| `batch.work-delay-ms` | `2` | Simulated work per student. `0` for fast testing |
| `batch.max-attempts` | `3` | Runs of a failed master (the first plus resumes) before a new master starts |
| `batch.scheduler.enabled` | `true` | Turn the scheduled runs on or off |
| `batch.scheduler.initial-delay` | `PT0S` | Delay before the first scheduled run |
| `batch.scheduler.fixed-rate` | `PT60M` | Time between scheduled runs |

## Logging and actuator

- SQL logging is off. Turn it on with `logging.level.org.hibernate.SQL=DEBUG` ([logs.md](logs.md)).
- Only the `health` and `info` actuator endpoints are exposed ([api.md](api.md#actuator)).

*See also:* [how-it-works.md](how-it-works.md) · [getting-started.md](getting-started.md)
