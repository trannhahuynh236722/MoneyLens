# BACKEND-03B1 session database foundation

Status: migration proposals only. Nothing is registered with Flyway/Liquibase, Spring SQL
initialization, or startup. Both UP and DOWN are entirely commented out. QA executes
the exact enclosed SQL, not a separately maintained copy.

## Users evidence and preflight

The available baseline is src/test/resources/qa/auth-users-contract.sql, whose header
records a user-supplied/verified definition. It has ten columns: signed BIGINT auto-increment
user_id PK; full_name VARCHAR(120) NOT NULL; email VARCHAR(150) NOT NULL UNIQUE;
nullable password_hash VARCHAR(255), avatar_url VARCHAR(1000), google_id VARCHAR(255) UNIQUE;
auth_provider ENUM('LOCAL','GOOGLE') default LOCAL; account_status
ENUM('ACTIVE','LOCKED','DELETED') default ACTIVE; created_at/updated_at TIMESTAMP with
CURRENT_TIMESTAMP and ON UPDATE on updated_at. Engine InnoDB, utf8mb4_unicode_ci.

On 2026-11-23 the user reported that phpMyAdmin SHOW CREATE TABLE users matches the QA fixture and auth_version is absent. The attached screenshots show PRIMARY(user_id), UNIQUE uq_users_email(email), UNIQUE uq_users_google_id(google_id), and neither proposed session table exists. SHOW CREATE and column absence are user-reported, not independently displayed in the screenshots. No agent connection to XAMPP was made. Repeat preflight before any future separately approved deployment; abort on drift or partial objects.

## Proposed schema

UP appends users.auth_version (signed BIGINT NOT NULL DEFAULT 0, CHECK >=0), preserving
all existing columns and rows without UPDATE/DELETE. FK user_id uses exactly the signed
BIGINT parent type. Session snapshots of auth_version intentionally have no version FK:
incrementing the user's version must invalidate, not block on, old sessions.

auth_sessions stores a random 16-byte session/family ID, user FK, version snapshot,
optional device metadata, nonnegative generation, UTC DATETIME(6) creation, rolling
expiry, absolute expiry and optional revocation. Device identity is metadata, not an
authentication factor or a uniqueness restriction. One user can have multiple sessions.

auth_refresh_tokens stores only a 32-byte SHA-256 digest, unique globally; numeric PK,
session FK, nonnegative generation UNIQUE within session, creation/expiry/used timestamps.
There is no raw refresh-token column. Session deletion cascades to token history;
physical user deletion cascades through sessions. UP/DOWN never delete users rows.
Every table is InnoDB; explicit indexes cover user session lookup, family/generation,
digest lookup and expiry.

The binary columns have one extra capacity byte (17/33) and CHECK exact lengths (16/32).
This is deliberate: in the inherited non-strict SQL mode a VARBINARY(32) value longer
than 32 could truncate to 32 before a length CHECK. Here truncation still leaves an
invalid length, so short AND long IDs/digests are rejected. Non-strict MariaDB may coerce
an explicit NULL auth_version to its default 0 with a warning: NOT NULL prevents stored
NULL, but does not guarantee rejection of malformed SQL input. Future writers must validate
non-null counters and use controlled increment statements; no global SQL mode is changed.
Timestamps must be supplied
in UTC. CHECKs reject negative counters, reversed expiries and use/revocation before creation.

Cross-row rules remain future service responsibilities under user->session->token locks:
version equality with users, one current generation, token expiry within family absolute
expiry, immutable consumed-token history, ACTIVE account checks, rotation/reuse handling.
No session runtime code is introduced here. Never purge spent tokens solely by their own
expiry: retain family history through absolute family expiry for reuse detection.

## Rollback and deployment boundary

MariaDB 10.4 DDL implicitly commits. ROLLBACK cannot undo UP, and failure midway may
leave partial schema. DOWN is an explicit compensating migration: child table, parent
table, then new users CHECK/column. QA verifies existing users values (including hashes,
timestamps, NULLs and providers) and original users SHOW CREATE survive up/down.
DML rollback of a hypothetical rotation is tested separately from schema rollback.

After real sessions are used, DOWN loses revocation/version history. Stop writers and
force sign-in/invalidate affected JWTs before any approved rollback; never drop history
while accepting old session JWTs. Snapshot schema/data beforehand. Validate each stage
and resume/repair manually after partial DDL failure, not blind reruns. DDL may lock or
rebuild users; production lock duration/grants/storage are not established by tiny QA.

## Isolated QA only

Run only SessionFoundationMigrationTest with -Dmoneylens.session.ddl.qa=true.
The test has no Spring application context and never reads application datasource config.
QaMariaDbSupport verifies a running local mariadb:10.4.32 container, random non-3306 port,
generated moneylens_ddl_ schema, exact metadata URL/catalog/version/SQL mode and enabled
FK/UNIQUE/CHECK enforcement before any statement. No host volume; reuse disabled.
Existing transaction migration tests are not selected; no full regression is required.

## Execution evidence

Final targeted run (shell-17), 2026-11-22: BUILD SUCCESS, 13 tests passed,
0 failures/errors/skips. MariaDB image 10.4.32, guarded port 64773, generated schema
moneylens_ddl_b2a6da6755f84abead01a520582b5031. JDK 21.0.7, Maven offline.
The first run had two incorrect assertions (seven refresh columns, and non-strict NULL
coercion); those assertions were corrected without relaxing the migration constraints.
Evidence: target/surefire-reports/TEST-com.moneylens.backend.auth.SessionFoundationMigrationTest.xml.
Only this migration suite was executed; no runtime auth/JWT/Android changes or XAMPP access.

BACKEND-03B1: PASS on the user-reported schema comparison and the existing 13/13 isolated QA evidence. Production migration remains inactive and unapproved.

