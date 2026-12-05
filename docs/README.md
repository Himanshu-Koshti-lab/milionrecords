# Parallel Batch Monitor documentation

Start with the [README](../README.md) to run the app. Each page below covers **one topic**. Pick the group that fits what you're doing.

## Using it

| Page | Read it to… |
|---|---|
| [Getting started](getting-started.md) | set up the database, build and run |
| [Dashboard](dashboard.md) | start, stop and follow runs in the monitoring UI |

## Running it

| Page | Read it to… |
|---|---|
| [Configuration](configuration.md) | look up any setting (the only list of them) |
| [Logs](logs.md) | read the logs of a run, and check a run in the database |

## Understanding and changing it

| Page | Read it to… |
|---|---|
| [How it works](how-it-works.md) | follow a run step by step: sub-batches, threads, resume, stop |
| [API](api.md) | call any endpoint |
| [Development](development.md) | find your way around the code, run the tests, cut a release |
| [CHANGELOG](../CHANGELOG.md) | see what changed in each release |

## How these pages are organised

The pages follow the SOLID principles, applied to writing:

- **Single responsibility.** Each page covers one topic. Facts don't repeat: a setting is described only in
  [configuration.md](configuration.md), and an endpoint only in [api.md](api.md). Other pages link to them.
- **Open for extension.** A new feature gets a new page and a new row above, so existing pages don't need rewriting.
- **Same shape everywhere.** Every page opens with what it covers, then gives steps or tables, then a *See also* line.
- **Separate audiences.** Users, operators and developers each have their own group, so nobody has to read past what
  they don't need.
- **Depend on the source of truth.** Pages describe behaviour and link to the reference pages; they don't copy
  defaults that could drift.

Screenshots are in [screenshots/](screenshots/).
