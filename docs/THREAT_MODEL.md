# Threat model

Assets: user money, the ledger's correctness, device keys, the server's voucher key.
Actors: honest users, a payer with a modified app, a dishonest shop, someone who intercepts
requests, a stolen phone.

| # | Attack | Mitigation | What is left |
|---|---|---|---|
| T1 | **Double-spend**: a payer signs two payments with the same money to two shops. | Money is locked in `OFFLINE_ESCROW` first and spending is capped by a server-signed voucher. Each payment has a unique counter and a running total, all signed. Reusing a counter or going past the voucher is proof of cheating: device frozen, fraud alert saved. | Payments made after the escrow ran out are rejected. Loss per device is capped at the voucher limit. |
| T2 | **Replay**: the same payment is uploaded again. | `payment_id` and `(device_id, counter)` are unique keys; the second upload returns `DUPLICATE` and moves no money. Payments older than 7 days are rejected. | None. |
| T3 | **Tampering**: someone changes the amount or payee after signing. | The device's Ed25519 signature covers every field. | None. |
| T4 | **Forged payment** using another person's device id. | Signature checked against the registered public key. Logged as a fraud alert, but the real device is not frozen, or an attacker could lock victims out. | None. |
| T5 | **Voucher-load replay**: resending a signed "load ₹X" request. | The request is signed by the device and its timestamp must be newer than the last accepted one and within ±5 minutes. | None. |
| T6 | **Fake voucher** shown to a shop. | Vouchers are signed by the server's Ed25519 key; the shop checks the signature offline with the public key from `GET /api/v1/keys`. | A shop that never downloaded the key cannot check. |
| T7 | **Stolen phone**. | Ops can freeze a device; spending is capped by the voucher; unspent escrow is refunded on expiry. On Android the key would sit in the Keystore behind a PIN. | The thief can spend the rest of the voucher before the freeze reaches offline shops. |
| T8 | **Ledger corruption** by a bug. | Double-entry posting, row locks in id order, `@Version`, nightly reconciliation of four rules. | Reconciliation detects direct database edits but does not prevent them. |
| T9 | **Shop claims a payment it never got.** | Only payer-signed payments can move money. | None. |
| T10 | **Phone clock changed.** | Signed time must be within the voucher's validity and not in the future beyond 5 minutes. | A phone can backdate within the voucher window; this does not create money. |
| T11 | **Payment details seen in transit.** | Use HTTPS for the API. | Payments are signed, not encrypted, so the shop sees the payment it receives. |
| T12 | **Server key leak.** | The key is in the database and never leaves the server. | A real deployment would keep it in an HSM or a key vault and rotate it. |

## Out of scope

* The Android app and hardware key attestation; `device-simulator` stands in for it.
* Real bank / NPCI integration; the `SYSTEM` account stands in for the bank.
