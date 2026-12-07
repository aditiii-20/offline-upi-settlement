# Offline UPI Settlement Platform

Pay with UPI when there is no internet. Phones pass encrypted payments to each other over a
Bluetooth-style mesh; whichever phone reaches a network first (a *bridge*) uploads them. The
backend settles every payment **exactly once**, makes **double-spending impossible beyond a
pre-locked offline balance**, and **detects and freezes** any device that tries.

Java 21 · Spring Boot 3.5 · Spring Security · Spring Data JPA · Flyway · PostgreSQL · Kafka ·
Redis · Resilience4j · Micrometer / Prometheus / Grafana · OpenTelemetry / Jaeger ·
Testcontainers · Docker Compose · GitHub Actions

## Design highlights

| Challenge | How this project handles it |
|---|---|
| Offline, a sender could pay two shops with the same money, and a payment the receiver accepted could later be rejected | **Offline vouchers** backed by escrow: money is locked before going offline, so every accepted payment up to the limit is guaranteed. **Counter-based double-spend detection** with automatic device freeze and fraud alerts |
| Anyone could forge a payment or post packets | Every payment **Ed25519-signed by a device key**; bridges authenticate with **HMAC over the body** |
| Server keys must survive restarts and rotation, or in-flight packets are lost | **Persistent, rotatable keys** with `keyId` in every packet; retired keys still decrypt; private keys encrypted at rest |
| The same packet arrives many times through many bridges | **Database-enforced exactly-once**: unique keys on packet hash, payment id and `(device, counter)`, plus a Redis fast path |
| Money must never be created or lost | **Double-entry ledger** with nightly **reconciliation** of four invariants |
| Thousands of bridges reconnect at once after an outage | **Event-driven microservices**: gateway, Kafka, settlement, transactional **outbox**, notifications, dead-letter topic |
| Overload must slow bridges down, not lose packets | Per-bridge **rate limiting**, **bulkhead** and **circuit breaker** (`429` / `503` + `Retry-After`) |
| Durable, versioned storage | PostgreSQL + Flyway; H2 only in tests |
| Correctness under races and attacks | **34 automated tests** (46 with the PostgreSQL re-run) incl. 50-bridge concurrency, racing double-spends, tamper and forgery cases; the settlement suite re-runs on real PostgreSQL via Testcontainers |
| Seeing what the system is doing | Prometheus metrics, Grafana dashboard, distributed tracing across HTTP and Kafka |

## Architecture

```mermaid
flowchart LR
    subgraph Offline
      A[Payer phone] -- BLE / Wi-Fi Direct --> B[Relay phones] -- gossip, TTL --> C[Bridge phone]
    end
    C -- "HMAC-signed batch" --> G[bridge-gateway]
    G -- dedupe --> R[(Redis)]
    G -- packets.ingested --> K[[Kafka]]
    K --> S[settlement-service]
    S --> P[(PostgreSQL ledger)]
    S -- outbox --> K
    K -- settlement.events --> N[notification-service]
```

* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — services, payment lifecycle, the settlement
  decision table, data model, invariants, reliability choices.
* [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) — 14 attacks and their mitigations.

### How double-spending is stopped

1. **Before going offline** the phone asks for a voucher. The ledger moves ₹X from `MAIN` to
   `OFFLINE_ESCROW`, and the server returns a voucher signed with its Ed25519 key. A merchant can
   verify that signature with no network.
2. **Each offline payment** carries `counter` (unique per device) and `cumulativeSpent`, all
   signed by the device key, which on Android lives in the hardware Keystore.
3. **At settlement**, `(device_id, counter)` is a primary key. A second, different payment with
   the same counter is signed proof of cheating: it is rejected, the device is frozen and a fraud
   alert is raised. Spending past the voucher is caught the same way. Because the voucher is fully
   backed by escrow, honest merchants are paid even when the payer cheats, up to the limit.

## Modules

| Module | Port | What it does |
|---|---|---|
| `common` | – | Wire protocol: hybrid RSA-OAEP + AES-256-GCM, Ed25519, packet sealing, HMAC bridge auth |
| `bridge-gateway` | 8080 | Authenticates bridges, rate-limits, de-duplicates, queues to Kafka |
| `settlement-service` | 8081 | Accounts, devices, vouchers, ledger, settlement engine, fraud, keys, outbox, reconciliation |
| `notification-service` | 8082 | Payer/payee notifications from settlement events, idempotent |
| `device-simulator` | – | Phones, mesh gossip, the end-to-end demo and the reconnection-surge load test |

## Run it

Requirements: JDK 21+, Docker.

```bash
./mvnw -DskipTests package
docker compose up --build -d
```

Then:

```bash
java -jar device-simulator/target/device-simulator-0.1.0-SNAPSHOT.jar demo
```

The demo opens accounts, loads vouchers, makes offline payments, gossips them across 9 phones,
uploads them through two bridges (so the gateway sees duplicates), has a modified client sign the
same money twice, and prints settlement results, the fraud alert, balances and the ledger check.

| UI | URL |
|---|---|
| Grafana dashboard | http://localhost:3000 (folder *Offline UPI*) |
| Jaeger traces | http://localhost:16686 |
| Prometheus | http://localhost:9090 |

**Grafana during a 5,000-payment surge:** ingest burst, settlement draining the Kafka backlog,
consumer lag back to about zero, no ledger mismatches.

![Grafana dashboard during a surge](docs/images/grafana-dashboard.png)

**Jaeger:** one bridge upload traced from the gateway through Kafka into the settlement service.

![Jaeger trace of a bridge upload](docs/images/jaeger-trace.png)

### Reconnection-surge load test

```bash
java -jar device-simulator/target/device-simulator-0.1.0-SNAPSHOT.jar surge --payers=100 --packets=50000 --copies=2 --concurrency=32 --batch=200
```

It signs and seals the payments, uploads each one twice through concurrent bridges, waits for
settlement to drain and prints a Markdown table: ingest throughput, upload latency p50/p95/p99,
duplicates dropped, `429`/`503` back-pressure, end-to-end settlement throughput and the
reconciliation result.

**Results** (run on 2026-12-07; laptop, Intel Core i7-1185G7 4 cores / 8 threads, 32 GB RAM; whole
stack in Docker Desktop on WSL2, 8 vCPU / 16 GB; numbers depend on hardware):

| Metric | Value |
|---|---|
| Unique offline payments | 50,000 |
| Packet copies uploaded (x2 bridges) | 100,000 |
| Upload requests (batch 200, 32 concurrent) | 500 |
| Gateway ingest time | 44.3 s |
| Gateway ingest throughput | 2,258 packet copies/s |
| Upload latency p50 / p95 / p99 | 2318 / 6125 / 8861 ms |
| Queued to Kafka / dropped as duplicate | 50,000 / 50,000 |
| Back-pressure responses 429 / 503 | 0 / 0 |
| Settled + rejected | 50,000 of 50,000 |
| Time until every payment was settled | 386.3 s |
| End-to-end settlement throughput | 129 payments/s |
| Ledger reconciliation | balanced |

Every duplicate copy was dropped, every payment settled exactly once, and the ledger stayed
balanced. Ingest finished in 44 s while settlement took 386 s, so settlement is the bottleneck.

## Tests

```bash
./mvnw verify
```

| Suite | Covers |
|---|---|
| `ProtocolTest` | Encryption round trip, flipped-bit tamper, relabelled key id, forged amount, voucher signature |
| `SettlementEngineTest` | Escrow-to-payee settlement; **same packet from 50 bridges at once settles once**; re-sealed copies; reused counter → double-spend + freeze; **two payments racing on one counter settle exactly one**; overspend; lying about cumulative spend; tampered / unknown-key / forged packets; key rotation; voucher expiry refund; stale and future-dated packets; unknown payee. Every test ends with a full ledger reconciliation |
| `PostgresSettlementEngineTest` | All of the above on real PostgreSQL (Testcontainers; skipped without Docker, runs in CI) |
| `ApiTest` | Ops auth, signed voucher loading and offline verification, replay and wrong-key rejection, problem-details errors |
| `KafkaPipelineTest` | Kafka → settlement → outbox → Kafka; poison message → dead-letter topic without blocking |
| `GatewayTest` | HMAC auth, stale timestamps, de-duplication, malformed packets, rate limit `429`, Kafka outage `503` and safe retry |
| `NotificationServiceTest` | At-least-once delivery handled exactly once; rejection messaging |
| `MeshTest` | Gossip picks shortest routes; TTL bounds propagation |

## API

| Method | Path | Auth |
|---|---|---|
| `GET` | `/api/v1/keys` | public |
| `POST` | `/api/v1/devices/{id}/vouchers` | device Ed25519 signature |
| `POST` | `/api/v1/bridge/packets` (gateway) | bridge HMAC |
| `POST` | `/api/v1/ops/accounts`, `/api/v1/ops/accounts/{vpa}/deposits` | ops |
| `POST` | `/api/v1/ops/devices`, `.../{id}/freeze`, `.../{id}/unfreeze` | ops |
| `GET` | `/api/v1/ops/payments/{id}`, `/api/v1/ops/fraud-alerts`, `/api/v1/ops/stats` | ops |
| `GET` | `/api/v1/ops/ledger/reconciliation` | ops |
| `POST` | `/api/v1/ops/keys/{packet-encryption,voucher-signing}/rotate` | ops |
| `GET` | `/api/v1/notifications?vpa=` (notification service) | – |

## Roadmap

* Android client: Nearby Connections (BLE + Wi-Fi Direct), Keystore/StrongBox keys, key attestation.
* KMS / Vault for the master secret; mutual TLS for bridges.
* Risk scoring for merchants accepting offline payments; disputes workflow.
* Upgrade to Spring Boot 4.
