![EventRelay cover with three message stages and a delivery arrow.](.github/assets/project-cover.jpg)

# EventRelay

[![Verify](https://github.com/vignesh28102006/EventRelay/actions/workflows/verify.yml/badge.svg)](https://github.com/vignesh28102006/EventRelay/actions)

**What if the subscriber commits an invoice update and the delivery worker crashes before it gets the HTTP response?** EventRelay retries the same delivery ID. Its demo subscriber records one business effect and reports the repeated request. The [recovery experiment](docs/experiments.md) reproduces that exact failure.

Java 21 · Spring Boot · PostgreSQL · Kafka · Redis · Docker Compose · Prometheus · Grafana

![Delivery console with subscriber attempt history](docs/console.png)

## Run it locally

Install Docker with Compose. Copy `.env.example` to `.env` and set three different random alphanumeric values of at least 32 characters each. Leave this file out of version control.

```sh
docker compose build api
docker compose up -d --pull missing
```

The first command runs the Java tests and builds one image for all three application processes. Allow time for the Kafka health check and Spring startup.

| Local service | Access |
|---|---|
| [Delivery console](http://127.0.0.1:18080) | operator and OPERATOR_PASSWORD |
| [Grafana dashboard](http://127.0.0.1:13000/d/eventrelay) | admin and OPERATOR_PASSWORD |
| [Prometheus](http://127.0.0.1:19090) | Loopback only |
| [Receiver counters](http://127.0.0.1:18081) | Volatile demo totals |

Run `docker compose down` to stop the stack. PostgreSQL data persists. Receiver counters and simulated failures reset on receiver restart.

## Try a two-minute demo

1. Choose **invoice.paid** and **Fail twice, then accept**. Publish once. Analytics and email should each show two 503 responses and one 204.
2. Choose **invoice.issued** and **Recover after five failures**. Wait about ten seconds. Only analytics subscribes. The delivery enters the dead-letter queue.
3. Click **Show dead letters**, select the ID, and click **Replay delivery**. Return to recent deliveries to see the successful retry. The replay retains the original delivery ID and history.
4. Inspect the Grafana dashboard. Compare the attempt rate with the number of unique receipts.

## Delivery path

```mermaid
flowchart LR
    A[Operator or publisher] --> B[Spring API]
    B --> C[(PostgreSQL events and outbox)]
    C --> D[Kafka relay-events]
    D --> E[Routing consumer group]
    E --> F[(Delivery queue and history)]
    F --> G[Worker 1]
    F --> H[Worker 2]
    G & H --> I[Redis token buckets]
    G & H --> J[Signed webhook receiver]
    G & H --> F
```

- **Acceptance.** One PostgreSQL transaction writes the event and outbox entry. A repeated event UUID must match the original topic and JSON. The client can retry after a lost response.
- **Routing.** A dispatcher publishes IDs to six Kafka partitions. Three consumers share a group. The database enforces one job per event and subscriber. A sent notification with no routing record becomes eligible again after 30 seconds.
- **Delivery.** Two worker processes each run eight delivery loops. They claim due jobs using row locks and SKIP LOCKED. The HTTP call runs outside the transaction. A lease token prevents a late response from overwriting a replacement worker's result.
- **Backpressure.** A Redis Lua script shares one token bucket per destination. Compose sets 200 tokens per second with one second of burst capacity. Throttled work waits without spending an attempt. Redis failures pause sends until work can be reclaimed.
- **Failure handling.** HTTP 408, 429, 5xx and network errors retry with exponential backoff starting at 500 ms plus up to 249 ms of jitter. The fifth unsuccessful completed attempt dead-letters the job. Other non-2xx responses stop immediately. A manual replay resets the attempt budget.
- **Authentication.** Operators use session login and CSRF tokens. Workers send timestamped HMAC signatures to configured routes and do not follow redirects. See the [API and receiver contract](docs/API.md).

## Verification and limits

The [CI workflow](.github/workflows/verify.yml) runs the Compose experiment, opens the dashboard in Chrome, checks Prometheus and Grafana, and renders the [Kubernetes manifests](infra/k8s/README.md). Run `mvn verify` with Java 21 for the policy tests. See [results and résumé notes](docs/experiments.md).

This is a single-operator sandbox. It uses one Kafka broker, a single API process, static subscriptions, a shared receiver secret and a volatile subscriber receipt store. There is no global ordering guarantee. Expired leases can cause repeat HTTP requests. A real receiver needs durable deduplication. Keep the demo private and use synthetic data only. No cloud resources are required.
