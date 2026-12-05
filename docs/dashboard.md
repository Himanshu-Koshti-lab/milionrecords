# Dashboard

The monitoring UI at **http://localhost:8080/**. It is plain HTML and JavaScript served by Spring Boot, with no build
step. It refreshes every 2 s and follows the system's light or dark setting.

![Batch Monitor while a run is in progress](screenshots/dashboard-running.png)

## Parts of the page

| Part | Shows |
|---|---|
| **Layout** | At 1700 px and wider, two halves: the selected run on the left (header, tiles, progress, timeline); **Start a run**, **Run history** and **Sub-batches** on the right. On narrower screens the halves stack, run first |
| **Top bar** | Whether a run is in progress (*Batch running*, *Stopping…*, *Idle*), and an auto-refresh switch |
| **Run header** | The run's threads, for example "20 virtual threads" |
| **Tiles** | Students processed; sub-batches done, with running, failed and waiting counts; duration; and the attempt number (above 1 means the run was resumed) |
| **Progress** | The overall % of students, and one cell per sub-batch, coloured by status. Hover a cell for details. Above 120 sub-batches the cells switch to a compact grid |
| **Sub-batch timeline** | When each sub-batch started and ended. Bars that overlap ran in parallel. Above 60 sub-batches the rows shrink and lose their labels, so the whole run fits in one view |
| **Sub-batches / Run history** | Tables of the selected run's sub-batches, and of all runs with their threads. Click a past run to inspect it; click the latest to follow live runs again |

Statuses always appear as an icon plus a label (✓ Completed, a spinner for In progress, ○ Waiting, ✕ Failed), never
as colour alone.

## Starting and stopping a run

The **Start a run** panel has three fields. Your browser remembers all three.

| Field | Range | Default |
|---|---|---|
| **Students** | 1 to 2,000,000 | 100,000 |
| **Threads** | 1 to 100 | 5 |
| **Virtual threads** | on or off | off |

Below *Threads*, the panel shows the database connection pool's size. It warns in amber when you choose more
threads than there are connections, because the extra threads wait for one.

- **Run batch now** starts the run. It is disabled while a run is active.
- **Stop** (while a run is active): running sub-batches finish, and no new ones start.
- **Stop all** asks for confirmation, then also interrupts the running sub-batches.

A stopped run is resumed by the next run for the same number of students ([how resume works](how-it-works.md#resume)).
The defaults and limits are [settings](configuration.md#batch).

## Screenshots

| In progress (dark) | Finished |
|---|---|
| ![Dark mode, run in progress](screenshots/dashboard-running-dark.png) | ![Finished run with history](screenshots/dashboard-complete.png) |

These come from a real run with `--batch.chunk-size=1000 --batch.threads=3`: 10 sub-batches, 3 at a time.

**Two halves at 1920 px:** run #2 on the left. On the right, the run panel set to 20 virtual threads, with the warning
that only 10 database connections exist, then the run history and the sub-batches.

![Threads field, virtual threads and a run on 20 virtual threads](screenshots/dashboard-virtual-threads.png)

**Stacked on a laptop (1366 px):** the run first, then the run panel and the tables at full width. Run #1 in the
history was killed mid-run and then resumed, which is why it shows 2 attempts.

![Dashboard stacked at 1366 px](screenshots/dashboard-laptop.png)

*See also:* [api.md](api.md) for the endpoints the dashboard calls
