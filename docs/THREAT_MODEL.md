# Threat model

Assets: user money, the ledger's correctness, device keys, server keys.
Actors: honest users, malicious payers, malicious relay/bridge phones, network attackers,
a stolen phone, an insider with database read access.

| # | Attack | Mitigation | Residual risk |
|---|---|---|---|
| T1 | **Double-spend**: payer signs two payments with the same money to two merchants. | Money is pre-locked in `OFFLINE_ESCROW`; payments are bounded by a server-signed voucher. Each signed payment carries a unique counter and cumulative spend. Reusing a counter or exceeding the voucher is signed proof of fraud: device frozen, fraud alert raised. | Merchants who accepted payments after the escrow was exhausted are rejected. Exposure per device is capped at the voucher limit (`maxVoucherPaise`). |
| T2 | **Replay**: a relay re-uploads an old packet. | `processed_packets` (packet hash), `offline_payments` (payment id) and `device_counters` unique keys; packets older than `maxPacketAge` are rejected. | None for settlement; a replay is a no-op. |
| T3 | **Re-encryption replay**: attacker re-seals the same signed payment to get a new packet hash. | De-dupe falls through to payment id and counter, which live inside the signed payload. | None. |
| T4 | **Tampering** by a relay (change amount or payee). | AES-256-GCM authenticates the ciphertext; the device's Ed25519 signature covers every field. | None. |
| T5 | **Eavesdropping** by relays. | Payload is encrypted to the server's RSA-3072 key. Relays see only `packetId`, `keyId`, `ttl`, `createdAt`. | Traffic analysis (timing, packet counts). |
| T6 | **Forged payments** from a fake device id. | Signature checked against the registered public key; failures are logged as fraud alerts but never freeze the real device (attacker could otherwise lock victims out). | — |
| T7 | **Malicious bridge** floods the gateway. | Bridges authenticate with HMAC-SHA256 over timestamp + body hash; ±5 min clock window; per-bridge rate limit; global bulkhead. | A legitimate but compromised bridge can still drop packets; packets gossip to other bridges too. |
| T8 | **Bridge hop-count lies**. | Hop count is advisory analytics only and never affects money. | — |
| T9 | **Stolen phone**. | Device key in hardware keystore behind PIN/biometric (Android client); ops can freeze a device; exposure capped at voucher limit; unspent escrow is refunded on expiry. | Thief can spend up to the remaining voucher before the freeze is known offline. |
| T10 | **Voucher load replay** (re-send a signed "load ₹X" request). | Request is signed by the device key and its timestamp must be strictly greater than the last accepted one and within ±5 min. | — |
| T11 | **Server key compromise**. | Keys rotated via ops API; packets carry `keyId`; private keys encrypted at rest with a master secret. | In production use KMS/HSM (AWS KMS, HashiCorp Vault Transit) instead of a config secret. |
| T12 | **Ledger corruption** by a bug or insider. | Double-entry, pessimistic row locks in id order, optimistic `@Version`, nightly reconciliation of all invariants with an alerting metric. | Detects, does not prevent, direct DB edits; pair with DB audit logging. |
| T13 | **Merchant fraud**: merchant claims a payment it never received. | Only payer-signed instructions can move money. | — |
| T14 | **Clock manipulation** on the phone. | Server enforces `createdAt` within voucher validity and not in the future beyond skew; voucher validity is short (72 h default). | A phone can backdate within the voucher window; this does not create money. |

## Out of scope for this repository

* The Android client and hardware key attestation (Play Integrity / Key Attestation). The
  `device-simulator` stands in for it.
* Integration with NPCI / bank CBS. The `SYSTEM` funding account stands in for the bank.
