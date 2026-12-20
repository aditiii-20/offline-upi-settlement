-- Client-supplied Idempotency-Key for money-moving HTTP calls. A retried request with the same key
-- gets the first response back instead of moving money twice. The primary key is the race guard:
-- two concurrent requests with one key cannot both insert it.
create table idempotency_keys (
    idempotency_key varchar(100)  primary key,
    operation       varchar(40)   not null,
    request_hash    varchar(64)   not null,
    response_json   varchar(4000),
    created_at      timestamp with time zone not null
);
