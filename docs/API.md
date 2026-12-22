# Operator API

Use a signed-in operator session. The default Spring login is at /login. GET /api/overview returns a masked CSRF token. Supply it as X-CSRF-TOKEN on JSON POSTs using the same session. See [the integration client](../tests/system.py) for the login exchange.

## Publish

POST /api/events

```json
{
  "id": "a8974099-6316-4fc5-8bb1-63a94a480590",
  "topic": "invoice.paid",
  "payload": {"invoiceId": "inv-42", "amountCents": 4900}
}
```

Generate a UUID per business event. Keep the ID and payload unchanged on network retries. A first insert returns accepted=true. An equivalent retry returns accepted=false. A conflict returns HTTP 409. Payloads must be JSON objects up to 16 KiB after serialization. The API has two static topics.

| Topic | Destination paths |
|---|---|
| invoice.issued | /analytics |
| invoice.paid | /analytics and /email |

## Inspect and recover

| Method | Path | Returns |
|---|---|---|
| GET | /api/overview | Counts, pending routing, 40 recent deliveries and CSRF token |
| GET | /api/events/{eventUUID} | Materialized jobs, empty until routed |
| GET | /api/deliveries/{deliveryUUID} | Ordered attempt history including recovery and manual replay |
| GET | /api/dead | Oldest 100 dead letters |
| POST | /api/deliveries/{deliveryUUID}/replay | Requeues one dead delivery. Other states return 409 |

## Receiver contract

EventRelay POSTs JSON containing id, topic and payload. Validate the signature using the **exact body bytes**, including whitespace, before parsing JSON. The signed input concatenates the Unix timestamp in seconds, delivery UUID, destination name without leading slash, and body with a single period between fields. The X-Signature header is the lowercase hexadecimal HMAC-SHA256 digest under SIGNING_KEY. X-Timestamp and X-Delivery-Id carry the first two fields.

The [Python fixture](../infra/receiver.py) uses constant-time comparison and a five-minute timestamp window. It counts a delivery ID once and reports repeat receipts separately. A durable subscriber should commit its unique receipt and business update atomically before returning 2xx. Keep IDs across retries and replays.

The fixture accepts optional payload.simulation values. flaky returns two 503 responses. outage returns five 503 responses. slow delays its first response for six seconds after recording the receipt. reject always returns 422. Any other ordinary event succeeds. The fixture is for isolated tests only.
