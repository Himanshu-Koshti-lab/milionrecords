# API

Every endpoint. They return JSON, and the dashboard uses the same ones.

## Runs

| Endpoint | Response |
|---|---|
| `POST /trigger-scheduler[?count=N][&threads=T][&virtualThreads=true\|false]` | Starts a run over the first `N` students in the background, with `T` sub-batches in parallel, on platform or virtual threads. Each parameter defaults to its [setting](configuration.md#batch). **202** `{"message":"Batch processing triggered for 100,000 students on 5 platform threads."}`. **400** if `N` or `T` is out of range. **409** if a run is already in progress |
| `POST /stop-batch[?now=true]` | Stops the run in progress ([how](how-it-works.md#stop)). **202**, or **409** `{"message":"No batch run is in progress."}` |
| `GET /batch-status` | `{"running": true \| false, "stopping": true \| false}` |
| `GET /batch-settings` | `{"defaultStudentCount": 100000, "maxStudentCount": 2000000, "defaultThreads": 5, "maxThreads": 100, "defaultVirtualThreads": false, "connectionPoolSize": 10}` |

## Data

| Endpoint | Response |
|---|---|
| `GET /getMasterTable` | All master batches, newest first |
| `GET /fetch-subBatchData[?masterId=N]` | The sub-batches of master `N` (default: the latest). Student IDs are left out; `studentCount` is returned instead |
| `GET /getStudentById?id=N` | One student, or **404** |

## Examples

```bash
curl -X POST 'localhost:8080/trigger-scheduler?count=250000'
curl -X POST 'localhost:8080/trigger-scheduler?count=250000&threads=40&virtualThreads=true'
curl -X POST 'localhost:8080/stop-batch'            # let running sub-batches finish, start no more
curl -X POST 'localhost:8080/stop-batch?now=true'   # interrupt running sub-batches too

curl localhost:8080/getMasterTable
# [{"masterId":1,"startTime":"2026-11-29T11:17:16.088","endTime":"2026-11-29T11:17:48.357","status":"COMPLETE",
#   "attempts":2,"requestedCount":10000,"threads":5,"virtualThreads":false,"totalSubBatches":5,"processedCount":10000}]
curl 'localhost:8080/fetch-subBatchData?masterId=1'
# [{"id":1,"batchNumber":1,"status":"COMPLETED","startTime":"...","endTime":"...","masterBatch_id":1,"studentCount":2000}, ...]
curl 'localhost:8080/getStudentById?id=42'
# {"id":42,"name":"Rohan 9117","deptName":"Electronics","age":26}
```

## Actuator

| Endpoint | Purpose |
|---|---|
| `GET /actuator/health` | Application and database health |
| `GET /actuator/info` | Application info |
