# Agency tariff operation rollout and recovery

This is a release procedure for review. Keep production ingress rules, firewall and service configuration under a separate approved change.

## Migrate with writes closed

1. Close both agency PUT and POST at ingress. Allow backend connections only from the trusted ingress. Stop and drain all writers of users and agency tariff rows, including bulk imports. Record DB instance identity and backup position. Keep the prior schema and binary available for inspection.
2. On the verified database, explicitly baseline the separate Accounts and Prices Flyway histories at version 0 if necessary. The profiles are `accounts-schema-migrations` and `prices-schema-migrations`. Use a scoped migration account and protected settings for credentials. Do not copy connection settings from the application.
3. For each profile migrate to target 1. Run `BackfillInstanceUuids.java` with the relevant scope and verified catalog using the JDBC driver on the classpath. The helper requires explicit `APE_IDENTITY_JDBC_URL`, `APE_IDENTITY_JDBC_USER` and `APE_IDENTITY_JDBC_PASSWORD` in its environment. Confirm JDBC target identity as the release operator before using these values. The helper checks catalog before DML and commits batches of only previously null UUIDs. Check uniqueness, v4 and absence of nulls.
4. Continue migration and validate both histories. Accounts V2/V3 require and protect identity. Prices V2/V3 require and protect tariff identity. Prices V4 creates the journal. The MySQL profile uses InnoDB. The H2 fixture selects `-Dape.identity.migration-dialect=h2 -Dape.identity.migration-engine=` with a disposable `MODE=MySQL;DATABASE_TO_LOWER=TRUE` database.
   When running Flyway's Maven plugin against H2, use a throwaway H2 server bound to 127.0.0.1 with the H2 driver on the server JVM's classpath. H2 compiles the SQL triggers there. The in-process Maven plugin classloader alone does not provide H2 to that compiler.
5. For interruption during backfill, run the backfill again. For interrupted nontransactional MySQL DDL, inspect actual columns, indexes, triggers and Flyway history while writers remain stopped. If none of the failed migration's DDL was applied, an authorized migrator can repair history and rerun. If DDL was already applied or partially applied, reconcile the schema with the approved script and verify the resulting definition before any history repair. Do not blindly clean, rerun or mark a migration as applied.
6. Start the compatible binary with writes closed. Older sessions and remember-me cookies need a fresh sign-in. A numerically keyed legacy draft is not attributed to the current account and no old PUT is retried. Confirm the new application and assets are served before considering opening writes.

## Local permission

Set `ape.prices.write-control-directory` to an existing POSIX directory owned by the application operator with mode 0700. Omit the property to disable local permission. Startup creates a private directory for this process and logs the launch UUID and the database fingerprint after checking the schemas. The directory is local to the host and never served by the application. No endpoint opens the gate.

After validating the database and confirming the journal is complete, the operator atomically publishes a regular 0600 file named `command` in that process directory. Its entire content is `allow <launch-uuid> <database-fingerprint>`. Write to a temporary file in the same private directory and rename it into place. On the next admissible API request the process consumes the command, checks the launch and database, and records the permission in memory. An invalid command closes the gate. Publish `revoke <launch-uuid>` in the same way, and immediately close ingress to stop new requests. A revoke closes admission when consumed and does not roll back an already admitted request. Verify drain or isolation separately. Do not reuse process directories or allow tokens after restart.

This is the local candidate for review. The actual production mechanism for operator access, authenticated external closure, and routing only to manually permitted instances requires owner approval. Do not enable the old writer as fallback.

## Recover or roll back

1. Close ingress before stopping writers. Wait for in-flight transactions or isolate the old application and old DB so they cannot write to the recovered environment.
2. Restore transactions for tariffs, account and tariff UUIDs, and operations from one consistent position. Apply subsequent complete transactions only from a trusted source. Check database identity, both histories, terminal state consistency, no committed CLAIMED, and backups and recovery evidence. Technical consistency does not prove that the journal includes every committed operation.
3. The operator must explicitly confirm journal completeness up to write closure. If this is not provable, leave both routes closed and retain the evidence. A restored instance stays closed after every restart. With a healthy schema public prices and Calculator 2.0 remain available.
4. An application rollback keeps the migrated database and journal. Gate both routes in front of the old binary and prevent direct backend access. If the old binary cannot generate or validate instance UUIDs, keep registration, account administration and other authenticated writes closed on that binary. Use an approved compatible binary before re-enabling those paths. Never restore an older snapshot over later acknowledged operations just to roll back application code.


## Synthetic verification

Run the HTTP integration suite with its default disposable H2 fixture, with `-Dape.test.agency.mysql=true` for the owned local MySQL 8 process, and separately with `-Dape.test.agency.mysql=true -Dape.test.agency.mysql57-fixture=true` against a provisioned disposable MySQL 5.7.42 container. The 5.7 fixture requires a fresh `ape_4g_it_<12 hex>` schema, the verified server UUID, the synthetic test password in `APE_PAPER_IT_PASSWORD` and loopback port 13307. Never point it to an existing application schema.

The Firefox runner at `src/test/browser/run_prices_agency_editor.py` starts its own process and synthetic H2 database from the compiled application and checks the PID, pinned H2 version, catalog, fixture marker and seven baseline prices. Its optional `--legacy-classes` argument must refer to a separately compiled baseline checkout. It exercises rollback on a copied synthetic DB with the legacy application reachable only on loopback behind the fixture's closed ingress. Run the heavy scenarios sequentially.
