# Refresh rotation contract — BACKEND-03B2C

Rotation is a standalone top-level operation. Callers must not start a transaction before
rotate(): the service rejects ambient transactions before digest/SQL. The internal
REQUIRES_NEW remains deliberate: ROTATED and REUSED are returned only after commit;
reuse revocation is committed rather than rolled back by an authorization exception.
An INSERT failure rolls back consume/generation/insert. A commit error has an unknown
outcome; callers must not retry the old token. Do not catch a REUSED status and attempt
to undo revocation. Future writers must lock user -> session -> token in that order.
The result is not an access-token or HTTP implementation.

Each consumed token remains a replay marker through absolute family expiry. An old token
seen again revokes the family even if its own expiration or rolling session expiry passed
while the absolute expiry remains. Strict replay protection intentionally treats a lost
response retry and a competing refresh as reuse. The Android client should serialize
refresh using single-flight per account/session, atomically save the returned token before
releasing waiters, and disable automatic retries for refresh. A transport failure after
sending, process death, storage failure or an ambiguous commit means reauthenticate;
never retry a possibly consumed token. Client coordination across processes must be
addressed explicitly if multiple processes can refresh.

Future idempotent recovery requires a separate reviewed design and likely new schema:
a request identifier alone is insufficient because possession of a stolen old token plus
that identifier could recover the successor. A proof-of-possession-bound request identity,
short retention, encrypted response or equivalent recoverable secret, transactional state,
replay/expiry policy and key lifecycle would need threat modeling and independent review.
Do not add a grace period or schema in this change.

The service logs neither inputs nor digests and its Result.toString omits the new token.
No HTTP endpoint/tracing exists here. Once integrated: disable/redact request/response bodies,
authorization/refresh headers, SQL bind and driver/proxy traces, APM spans/baggage and
exception messages before logging. Do not log exceptions containing credential values;
return generic errors. Deployment logging/APM settings and proxy behavior require separate
verification. Rotation exceptions can contain database/driver details; do not expose them.

MariaDB DATETIME(6) uses UTC application values. All expiration checks are exclusive.
Under schema CHECK absolute_expires_at >= expires_at; therefore an earlier absolute expiry
than session expiry is invalid schema data. Tests cover equal boundary and clamping.
