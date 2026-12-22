# Delivery experiments

## Crash after the side effect

In [run 51104648068](https://github.com/vignesh28102006/EventRelay/actions/runs/51104648068) the test stopped worker 2, sent one slow request, waited for the subscriber to record the delivery and killed worker 1 before the HTTP response. It then started worker 2. The replacement reclaimed the seven-second lease and obtained HTTP 204. The subscriber observed two receipts for one ID and counted one unique effect.

**7.57 seconds** elapsed from immediately after the kill command to observing the sent state, including replacement startup and polling. This is one observed recovery time. The first worker did not persist an HTTP result. Its missing result explains the LEASE_RECOVERED entry in the [recorded trace](run-51104648068.json).

## Batch experiment

After the recovery test both workers ran on one GitHub-hosted Ubuntu runner with the rest of the Docker Compose stack. Eight concurrent authenticated HTTP clients published 1,000 distinct invoice.paid events. Each event required one analytics and one email delivery. The timer started before the first publish and ended after polling confirmed 2,000 additional sent jobs with no pending routing.

| Measurement | First run | Second run |
|---|---:|---:|
| API publish rate | 108.04 events/s | 62.26 events/s |
| Publish p95 | 138.21 ms | 244.20 ms |
| Batch completion time | 15.42 s | 24.18 s |
| End-to-end delivery throughput | 129.71 deliveries/s | 82.70 deliveries/s |
| Additional unique subscriber receipts | 2,000 | 2,000 |
| Additional duplicate receipts in this batch | 0 | 0 |

[Run 51105223816](https://github.com/vignesh28102006/EventRelay/actions/runs/51105223816) repeated the experiment, including recovery in 10.33 seconds. The [second trace](run-51105223816.json) includes both the lease recovery and the acknowledgement. Chrome, Prometheus, Grafana and Kustomize checks also passed in this run.

The p95 is the 950th sorted HTTP publish duration. It measures acceptance, not webhook latency. Batch throughput includes ingestion, routing, HTTP delivery and polling overhead. The failure experiment is separate from these timings. These are short measurements on shared infrastructure, not production capacity estimates.

## Reproduce

Use a fresh isolated Compose project and synthetic data. [The system test](../tests/system.py) deliberately stops and kills its own workers. It requires an empty event table. Never point it at an active environment.

1. Start the stack from the README. Export OPERATOR_PASSWORD to match .env and set DISPOSABLE_STACK=yes in the test shell.
2. Install Python 3 with requests and selenium. Have Chrome available for the UI check.
3. Run `python tests/system.py`, then `python tests/browser.py`. The first produces results.json. The second checks retry history and monitoring and saves console.png.
4. Compare unique subscriber receipts with completed deliveries. A retried HTTP request can occur even when the final SQL state is correct.

## Résumé wording

- Built a Java 21 webhook platform with a PostgreSQL transactional outbox, Kafka consumer groups, Redis rate limiting and two concurrent delivery workers.
- Verified 2,000 signed webhook deliveries from 1,000 events in 15.42–24.18 seconds across two Docker Compose runs with eight concurrent publishers.
- Reproduced a worker crash after subscriber acceptance and verified recovery in 7.57–10.33 seconds with a stable delivery ID and one simulated business effect.

## Interview prompts

Why is a Kafka acknowledgment insufficient for HTTP exactly-once delivery? What happens if a worker returns after its lease has expired? Which operation prevents a duplicate fan-out? What would change if subscriber receipts needed to survive a receiver restart?
