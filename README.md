# Offline UPI Settlement

A Spring Boot backend for paying with UPI when there is no internet. Before going offline, a user
locks some money into an **offline voucher**. While offline, their phone signs payments and hands
them to the shop (by QR code or Bluetooth). When the shop's phone is back online it uploads
everything it collected, and the server settles each payment **exactly once**, catches anyone who
tries to **spend the same money twice**, and keeps a **double-entry ledger** that always balances.

The idea comes from [perryvegehan/UPI_Without_Internet](https://github.com/perryvegehan/UPI_Without_Internet).
This project rebuilds the server side with persistent storage, vouchers, fraud checks and tests.

**Tech:** Java 21 · Spring Boot 3.5 (Web, Data JPA, Security, Validation) · PostgreSQL · Flyway ·
JUnit 5 · MockMvc · Testcontainers · Docker Compose · GitHub Actions

## How it works

```mermaid
sequenceDiagram
    participant P as Payer phone
    participant M as Merchant phone
    participant S as Settlement service
    participant DB as PostgreSQL
    P->>S: Load voucher (online, request signed by device key)
    S->>DB: Move money MAIN -> OFFLINE_ESCROW
    S-->>P: Voucher signed by the server
    Note over P,M: No internet
    P->>M: Signed payment (QR / Bluetooth)
    M->>M: Check voucher signature offline
    Note over M,S: Back online
    M->>S: POST /api/v1/payments/sync
    S->>DB: Checks + ledger posting in one transaction
    S-->>M: SETTLED / REJECTED / DUPLICATE per payment
```

1. **Voucher.** The phone asks for a voucher of, say, ₹2,000. The ledger moves ₹2,000 from the
   user's `MAIN` account to their `OFFLINE_ESCROW` account, and the server signs the voucher with
   its Ed25519 key. A shop can check that signature with no network, so it knows the money exists.
2. **Offline payment.** Each payment carries a `counter` (one higher for every payment the device
   makes) and the running total spent against the voucher. The device signs all of it with its own
   Ed25519 key, so nobody can change the amount or payee afterwards.
3. **Sync.** Whoever gets internet first uploads the signed payments. Each one is settled in its
   own database transaction: escrow is debited, the shop is credited.

### How double-spending is caught

`(device_id, counter)` is the primary key of the `device_counters` table. A cheating app that signs
two *different* payments with the same counter can only get one of them in. The second one is
signed proof of cheating: it is rejected, the device is frozen and a fraud alert is saved. Spending
more than the voucher is caught the same way. Because the voucher money is already locked in
escrow, honest shops are paid even when the payer cheats.

## Design decisions

| Problem | What the code does |
|---|---|
| The same payment is uploaded more than once (shop and payer both sync) | `payment_id` is a primary key. A second upload with the same signed content returns `DUPLICATE`; the same id with *different* content is treated as fraud |
| Two uploads of the same payment arrive at the same moment | The database's unique keys make one transaction fail; it is rolled back and retried, and the retry sees the first one's rows (`ConcurrencyConflicts`, `SettlementService`) |
| Money must never be created or lost | **Double-entry ledger**: every transaction has equal debits and credits. `ReconciliationService` checks four rules nightly and on demand: debits = credits, each balance matches its entries, all balances sum to zero, escrow = unspent vouchers |
| Many payments hit the same account at once | Accounts are locked with `SELECT … FOR UPDATE` in ascending id order (no deadlocks), plus a JPA `@Version` column as a second guard |
| A client retries a deposit after a timeout | `Idempotency-Key` header: the key is saved before money moves; a retry gets the first response back (`Idempotent-Replayed: true`); reusing a key for a different request gives `422` |
| A voucher-load request is captured and sent again | It is signed by the device and its timestamp must be newer than the last one accepted |
| Unspent voucher money | A scheduled job closes expired vouchers and refunds what was not spent |
| Schema changes | Flyway migrations (`V1__schema.sql`, `V2__idempotency_keys.sql`) |

More detail: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md).

## Project layout

| Module | What it contains |
|---|---|
| `common` | Shared models (`PaymentInstruction`, `OfflineVoucher`) and Ed25519 signing helpers, used by the server and the simulator |
| `settlement-service` | The Spring Boot app: REST controllers, services, JPA entities, Flyway migrations |
| `device-simulator` | A command-line program that plays the phones and runs the end-to-end demo |

Inside `settlement-service`, code is split by feature: `account`, `device`, `voucher`,
`settlement`, `ledger`, `idempotency`, `keys`, `api`, `domain`, `error`, `config`.

## Run it

Requirements: JDK 21+ and Docker.

```bash
./mvnw -DskipTests package
docker compose up --build -d
java -jar device-simulator/target/device-simulator-0.1.0-SNAPSHOT.jar
```

The demo opens accounts, registers two phones, loads vouchers, makes offline payments, has a
modified app sign the same ₹400 to two shops, syncs everything (including one payment uploaded
twice), then prints the results, the fraud alert, balances and the ledger check:

```
4. Back online: both shops sync what they collected. Alice's phone also re-uploads her payment
   Alice -> Kirana  Rs 450        SETTLED
   Mallory -> Kirana Rs 400       SETTLED
   Alice -> Chai    Rs  30        SETTLED
   Mallory -> Chai   Rs 400       REJECTED  DOUBLE_SPEND
   Alice -> Kirana  (2nd upload)  DUPLICATE
   FRAUD ALERT DOUBLE_SPEND: Counter 1 already spent by payment 4040d834-...
   ...
   Reconciliation: BALANCED (debits = credits = Rs 9,380.00, sum of balances = Rs 0.00)
```

## Tests

```bash
./mvnw verify
```

27 tests run on an in-memory H2 database. The settlement and idempotency suites run a second time
on real PostgreSQL through Testcontainers (45 in total); those are skipped when Docker is not
running, and always run in CI.

| Suite | Covers |
|---|---|
| `SettlementEngineTest` | Escrow-to-shop settlement; **the same payment uploaded 50 times at once settles once**; **100 different payments into one account at once, no lost updates**; reused counter → double-spend + freeze; **two payments racing on one counter, exactly one settles**; overspend; lying about the running total; tampered and forged payments; voucher expiry refund; stale and future-dated payments; unknown payee. Every test ends with a full ledger reconciliation |
| `IdempotentDepositTest` | Retry with the same key credits once; same key, different amount → `422`; missing key → `400`; a failed deposit frees the key; 100 concurrent retries with one key credit exactly once |
| `ApiTest` | Ops login, voucher loading and offline verification, replayed and wrong-key requests, the sync endpoint, validation errors |
| `ProtocolTest` | Payment and voucher signatures, changed amount breaks the signature |
| `Postgres…Test` | The settlement and idempotency suites again on PostgreSQL 16 |

## API

| Method | Path | Auth |
|---|---|---|
| `GET` | `/api/v1/keys` | public |
| `POST` | `/api/v1/devices/{id}/vouchers` | device Ed25519 signature |
| `POST` | `/api/v1/payments/sync` | each payment's device signature |
| `POST` | `/api/v1/ops/accounts` | ops (HTTP Basic) |
| `GET` | `/api/v1/ops/accounts/{vpa}` | ops |
| `POST` | `/api/v1/ops/accounts/{vpa}/deposits` (requires `Idempotency-Key`) | ops |
| `POST` | `/api/v1/ops/devices`, `.../{id}/freeze`, `.../{id}/unfreeze` | ops |
| `GET` | `/api/v1/ops/payments/{id}`, `/api/v1/ops/fraud-alerts`, `/api/v1/ops/stats` | ops |
| `GET` | `/api/v1/ops/ledger/reconciliation` | ops |

## Limitations and next steps

* There is no Android app yet; `device-simulator` stands in for it. A real app would keep the
  device key in the Android Keystore.
* Payments are signed but not encrypted, so the shop can read the payment it receives (it needs to
  anyway). Encrypting for multi-hop relay between strangers would be the next step.
* The server's signing key is stored in the database. A bank would keep it in an HSM or a cloud
  key vault.
* There is no real bank integration; a `SYSTEM` funding account stands in for the bank.
