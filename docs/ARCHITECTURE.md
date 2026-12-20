# Architecture

One Spring Boot application (`settlement-service`) with a PostgreSQL database. Phones talk to it
over plain REST. A small shared library (`common`) holds the payment models and signing code, so
the server and the command-line phone simulator sign and check payments the same way.

## 1. Request flow

```
Controller  ->  Service (@Transactional)  ->  Spring Data JPA repository  ->  PostgreSQL
   api/          account/ device/ voucher/        domain/                     Flyway migrations
                 settlement/ ledger/ idempotency/
```

* `api/` holds the REST controllers and request/response records (`ApiModels`). Bean Validation
  checks request bodies; `GlobalExceptionHandler` turns errors into problem-detail JSON.
* `config/SecurityConfig` protects `/api/v1/ops/**` with HTTP Basic (role `OPS`). The voucher and
  sync endpoints are open at the filter level because each request carries a device signature
  that the service checks.

## 2. Accounts and the ledger

Every user has two accounts: `MAIN` and `OFFLINE_ESCROW`. A `SYSTEM` account stands in for the
bank, so the sum of every balance in the database is always zero.

Money only moves through `LedgerService.post(...)`, which writes one `ledger_transactions` row and
two or more `ledger_entries` rows whose debits equal their credits, and updates the balances.

| Transaction | Debit | Credit |
|---|---|---|
| Deposit | SYSTEM | user MAIN |
| Load voucher | user MAIN | user OFFLINE_ESCROW |
| Offline payment settled | payer OFFLINE_ESCROW | shop MAIN |
| Expired voucher refund | user OFFLINE_ESCROW | user MAIN |

`ReconciliationService` checks, nightly and on `GET /api/v1/ops/ledger/reconciliation`:

1. total debits = total credits;
2. each account's balance = the sum of its ledger entries;
3. all balances sum to zero;
4. total escrow = the unspent value of all active vouchers.

Every integration test also runs this check after it finishes.

## 3. Settlement checks

`SettlementService.settle(signedPayment)` runs these checks in order, in one transaction:

| # | Check | Result if it fails |
|---|---|---|
| 1 | Required fields present and within length limits | `MALFORMED` |
| 2 | Device is registered | `UNKNOWN_DEVICE` |
| 3 | Ed25519 signature matches the device's public key | `BAD_SIGNATURE` + fraud alert (device **not** frozen, since anyone can name a victim's device id) |
| 4 | Payment id already seen? Same content → `DUPLICATE`; different content → `DOUBLE_SPEND`, device frozen | |
| 5 | Device is active | `DEVICE_BLOCKED` |
| 6 | Payer VPA is the device owner | `PAYER_MISMATCH` |
| 7 | Amount > 0 and payer ≠ payee | `INVALID_AMOUNT` |
| 8 | Signed time not in the future (5 min skew) and not older than 7 days | `FUTURE_DATED` / `STALE` |
| 9 | `(device, counter)` not used before (insert into `device_counters`) | `DOUBLE_SPEND`, device frozen |
| 10 | Voucher exists, belongs to the device, is active and was valid when signed | `UNKNOWN_VOUCHER` / `VOUCHER_CLOSED` / `VOUCHER_EXPIRED` |
| 11 | Amount fits in the voucher's remaining balance and the running total is consistent | `OVERSPEND`, device frozen |
| 12 | Payee has an account | `UNKNOWN_PAYEE` |
| 13 | Ledger post: escrow → payee | `INSUFFICIENT_ESCROW` (should never happen if 10–11 pass) |

Rejections from step 4 onwards are saved in `offline_payments` with their reason, so ops can look
any payment up later.

## 4. Concurrency

* **Same payment, two uploads at once.** Both transactions try to insert the same `payment_id` (or
  the same `(device, counter)`). One fails with a unique-key violation, is rolled back, and is
  retried up to three times; on retry it finds the first one's row and returns `DUPLICATE`.
* **Different payments, same accounts.** `LedgerService` locks the involved account rows with
  `SELECT … FOR UPDATE`, always in ascending id order, so two transactions cannot deadlock and no
  update is lost. Each account also has a JPA `@Version` column.
* **Payments against one voucher.** The voucher row is locked (`PESSIMISTIC_WRITE`) while its
  remaining balance is checked and updated. The expiry job takes the same lock, so a late payment
  and the refund cannot both spend the remainder.
* **Deposit retries.** `IdempotencyService` inserts the `Idempotency-Key` row and flushes it
  before any money moves, so concurrent retries with the same key collide on the primary key and
  only one deposit happens.

These cases are covered by tests that start 2, 50 or 100 threads at the same instant, on H2 and on
PostgreSQL.

## 5. Data model

| Table | Purpose |
|---|---|
| `accounts` | Balance per (VPA, kind), with a `version` column |
| `ledger_transactions`, `ledger_entries` | Double-entry ledger |
| `devices` | Registered phones: owner, Ed25519 public key, status, last voucher-request timestamp |
| `vouchers` | Offline spending limits: limit, settled, refunded, status, validity |
| `device_counters` | Primary key `(device_id, counter)`: the double-spend guard |
| `offline_payments` | Every attributable payment, settled or rejected, with the reason |
| `fraud_alerts` | Double-spend, overspend and bad-signature events |
| `idempotency_keys` | Deposit keys, request hash and saved response |
| `server_keys` | The server's Ed25519 voucher-signing key pair |
