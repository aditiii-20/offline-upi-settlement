# Architecture

Offline UPI Settlement Platform: phones pay each other with no internet, packets hop
phone-to-phone over a mesh, and whichever phone reaches the internet first (a *bridge*)
uploads them. The backend settles every payment **exactly once**, and **double-spending is
impossible beyond a pre-locked offline balance** — and detected and frozen when attempted.

## 1. The two problems this solves

| Problem | Why it is hard | How this system solves it |
|---|---|---|
| **Offline double-spend** | The server cannot see an offline payment until hours later. A sender can pay two shops with the same money. | Money is moved into an **offline escrow** before going offline, and the server issues a **signed voucher** (spending limit). Every payment is **signed by a hardware-bound device key** and carries a **monotonic counter** and **cumulative spend**. Reusing a counter or exceeding the voucher is cryptographic proof of fraud: the device is frozen, and the receiver is still paid from escrow up to the limit. |
| **Reconnection surge** | When a network outage ends, thousands of bridges upload queued packets at once. Synchronous settlement collapses. | Bridges upload to a thin **gateway** that authenticates, rate-limits, de-duplicates and writes to **Kafka**, then returns `202`. Settlement consumers drain Kafka at their own pace. Notifications flow through a **transactional outbox**, so no event is lost or invented. |

## 2. Services

```mermaid
flowchart LR
    subgraph Offline["Offline world"]
      A[Payer phone] -- BLE / Wi-Fi Direct / QR --> B[Relay phones]
      B -- gossip, TTL --> C[Bridge phone<br/>has internet]
    end
    C -- "HMAC-signed batch<br/>POST /api/v1/bridge/packets" --> G[bridge-gateway :8080]
    G -- "dedupe" --> R[(Redis)]
    G -- "packets.ingested<br/>(acks=all, idempotent)" --> K[[Kafka]]
    K --> S[settlement-service :8081]
    S --> P[(PostgreSQL<br/>ledger)]
    S -- "outbox -> settlement.events" --> K
    K --> N[notification-service :8082]
    N --> P2[(PostgreSQL<br/>notifications)]
    S -. failed .-> D[[packets.ingested.DLT]]
```

| Module | Responsibility |
|---|---|
| `common` | Wire protocol: hybrid encryption, Ed25519 signatures, packet sealing/opening, shared records. No Spring. |
| `bridge-gateway` | Bridge authentication (HMAC-SHA256 + timestamp), per-bridge rate limiting, bulkhead back-pressure, Redis fast-path de-dupe, circuit breaker around Kafka. Stateless and horizontally scalable. |
| `settlement-service` | Accounts, devices, voucher issuance, double-entry ledger, settlement engine, fraud alerts, key rotation, transactional outbox, nightly reconciliation. The only service that moves money. |
| `notification-service` | Consumes settlement events and stores payer/payee notifications idempotently. |
| `device-simulator` | Plays the phones: generates device keys, loads vouchers, signs payments, gossips them over a virtual mesh, uploads through bridges, and runs the reconnection-surge load test. |

## 3. Payment lifecycle

1. **Online, before going offline.** The user registers a device public key (Ed25519, in
   production held in Android Keystore / StrongBox) and requests a voucher with a request
   signed by that key. The ledger moves the amount `MAIN -> OFFLINE_ESCROW` and the server
   returns a voucher signed with its own Ed25519 key:
   `{serial, deviceId, payerVpa, limitPaise, issuedAt, expiresAt}`.
2. **Offline payment.** The phone builds
   `PaymentInstruction{paymentId, deviceId, payer, payee, amount, counter, cumulativeSpent, voucherSerial, createdAt}`,
   signs it with the device key, then seals it for the server:
   RSA-OAEP(SHA-256) wraps a fresh AES-256-GCM key; the server `keyId` is bound as AAD.
   The merchant can verify the voucher signature and limits offline before accepting.
3. **Mesh.** The sealed `MeshPacket{packetId, keyId, ttl, createdAt, ciphertext}` gossips across
   phones. Relays cannot read or alter it (GCM tag), only forward it.
4. **Upload.** Any bridge uploads batches. The gateway verifies the bridge's HMAC, rate-limits,
   drops already-seen packet hashes and publishes to `packets.ingested` keyed by packet hash.
5. **Settlement** (one database transaction, see below), then an outbox row.
6. **Outbox publisher** relays `settlement.events`; notification service informs both parties.
7. **Voucher expiry.** After `expiresAt + settlementGrace`, unspent escrow is refunded to `MAIN`.

## 4. Settlement algorithm (one DB transaction)

```
packet hash already processed?                 -> DUPLICATE
unknown keyId                                  -> REJECTED UNKNOWN_KEY
decrypt / GCM tag / parse fails                -> REJECTED TAMPERED
unknown device                                 -> REJECTED UNKNOWN_DEVICE
device signature invalid                       -> REJECTED BAD_SIGNATURE   (+ fraud alert)
paymentId already settled, same payload        -> DUPLICATE  (re-encrypted copy)
paymentId already used, different payload      -> REJECTED DOUBLE_SPEND (+ freeze device)
device FROZEN / REVOKED                        -> REJECTED DEVICE_BLOCKED
payer != device owner                          -> REJECTED PAYER_MISMATCH
createdAt in future / older than max age       -> REJECTED FUTURE_DATED / STALE
counter already consumed by another payment    -> REJECTED DOUBLE_SPEND (+ freeze device, fraud alert)
consume counter (unique (device_id, counter))
lock voucher row (SELECT ... FOR UPDATE)
voucher missing / other device                 -> REJECTED UNKNOWN_VOUCHER
voucher closed / createdAt outside validity    -> REJECTED VOUCHER_CLOSED / VOUCHER_EXPIRED
settled + amount > limit or bad cumulative     -> REJECTED OVERSPEND (+ freeze device)
payee account missing                          -> REJECTED UNKNOWN_PAYEE
ledger: debit payer ESCROW, credit payee MAIN  (accounts locked in id order -> no deadlocks)
voucher.settled += amount
insert payment, processed_packet, outbox event -> SETTLED
```

Concurrency: the same packet arriving from 50 bridges at once, or two different payments
reusing a counter at once, race on unique constraints (`processed_packets.packet_hash`,
`device_counters(device_id, counter)`, `offline_payments.payment_id`). The loser's
transaction rolls back completely and is **retried once**; the retry sees the winner's
committed row and classifies itself correctly as `DUPLICATE` or `DOUBLE_SPEND`. Rejections
are normal results, not exceptions, so they commit and are auditable.

## 5. Data model (settlement-service)

| Table | Purpose |
|---|---|
| `accounts` | One row per `(vpa, kind)`; kinds `MAIN`, `OFFLINE_ESCROW`, `SYSTEM`. Cached balance + `@Version`. |
| `ledger_transactions`, `ledger_entries` | Double-entry journal. Every transaction's debits equal its credits. Balances are never edited without entries. |
| `devices` | Registered device public keys, status, last signed-request timestamp (anti-replay). |
| `vouchers` | Offline spending allowances: limit, settled so far, validity, status. |
| `device_counters` | `(device_id, counter)` primary key: each counter can be spent once. |
| `offline_payments` | Every attributable payment, settled or rejected, with reason, bridge and hop count. |
| `processed_packets` | Every packet hash ever seen, with outcome. The idempotency record. |
| `fraud_alerts` | Double-spend, overspend and forged-signature evidence. |
| `outbox_events` | Events written in the settlement transaction, relayed to Kafka afterwards. |
| `server_keys` | RSA packet keys and Ed25519 voucher keys, private halves AES-GCM-encrypted with a master secret. Retired keys still decrypt in-flight packets. |

## 6. Invariants checked by reconciliation

* Sum of all debits == sum of all credits.
* Sum of all account balances == 0 (the `SYSTEM` funding account mirrors external money).
* Each account's cached balance == net of its ledger entries.
* For each voucher, `settled <= limit` and `escrow >= sum(limit - settled)` of open vouchers.

The nightly `ReconciliationService` checks these and exposes the result at
`GET /api/v1/ops/ledger/reconciliation` and as the `offlineupi.reconciliation.mismatches` metric.

## 7. Reliability choices

| Concern | Choice |
|---|---|
| Lost upload | Gateway returns `202` only after Kafka acknowledges with `acks=all`. On failure it forgets the de-dupe marks so the bridge's retry is accepted. |
| Duplicate upload | Redis `SET NX` fast path in the gateway; the database unique key is the real guarantee. Redis outage fails open. |
| Poison message | Non-retryable errors (bad JSON) go straight to `packets.ingested.DLT`; transient errors retry 3 times first. |
| Lost notification | Transactional outbox: the event row commits with the ledger change. Publisher uses `FOR UPDATE SKIP LOCKED` so several instances can run. |
| Surge | Kafka buffers; per-bridge rate limiter (`429`), global bulkhead and circuit breaker (`503` + `Retry-After`). |
| Key compromise / rotation | Packets carry `keyId`; rotation keeps old keys decrypt-only. |
| Observability | Micrometer metrics to Prometheus/Grafana; OpenTelemetry traces across HTTP and Kafka to Jaeger. |

See [THREAT_MODEL.md](THREAT_MODEL.md) for attacks and mitigations.
