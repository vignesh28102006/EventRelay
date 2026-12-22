# EventRelay delivery plan · December 22–27, 2026

Goal: accept one business event, deliver to multiple subscribers, and demonstrate recovery even when processes fail.

| Target | Build | Evidence |
|---|---|---|
| Dec 22 | API, authenticated operator console, event model | Retry a client ID and reject conflicting payloads |
| Dec 23 | PostgreSQL outbox and Kafka fan-out | Replay notifications without duplicating work |
| Dec 24 | Delivery pool, Redis token buckets, HMAC, leases | Two workers deliver signed HTTP requests |
| Dec 25 | Retry history, dead letters, replay and failure injection | Demonstrate temporary and permanent subscriber faults |
| Dec 26 | Compose, Kubernetes, Prometheus and Grafana | Start a clean stack, validate manifests and inspect metrics |
| Dec 27 | Load experiment, recovery test, portfolio evidence | Publish a versioned release with measured results |

## Boundaries

Use one operator and an explicit list of trusted destinations. Request bodies never select URLs. Simulate two independent subscribers using isolated routes on a local fixture. Keep infrastructure private. No paid hosting.

A successful publish means the database committed the event and its outbox entry. Kafka consumers materialize delivery jobs. HTTP workers claim expiring leases and settle only if they still own the lease. Delivery is at least once until success or the attempt limit. Subscribers deduplicate by stable delivery ID. Operator replay preserves that ID.

## Follow-up

Per-tenant credentials, key rotation, retention, backup testing, managed Kafka replication, public TLS ingress and capacity tests across hosts are outside this single-host portfolio release.

## Release review

Completed December 22. The [first run](https://github.com/vignesh28102006/EventRelay/actions/runs/51104648068) exercised signed delivery, retries, replay, crash recovery and load. The [second run](https://github.com/vignesh28102006/EventRelay/actions/runs/51105223816) repeated those checks and verified the browser console, monitoring and Kubernetes rendering. See [measured results](docs/experiments.md).
