# APE Deploy 0.4.2 — isolated Java lab

Fixes one likely reason the 0.4.1 Java trial exited before binding to 127.0.0.1:18089: the harness did not explicitly set `APE_REMEMBER_ME_KEY`. 0.4.2 generates a random, one-run key locally; no secret is printed or loaded from the existing application. It also removes inherited `APE_`/`LAB_DB_` variables before configuring the child JVM to reduce accidental cross-environment contamination. Keeps the safe failure summary.

**Not a production deploy**. This test launches disposable Java on 127.0.0.1:18089, connecting to the *existing synthetic* MySQL on 127.0.0.1:13309. No systemd, SSH or VPS commands. Existing applications on 8088 and 8089 are not stopped or managed.

Run as regular user from repository root:

```sh
bash ops/deploy/run-ape-deploy-java-v042.sh
```

Expected if all works: `ALL REAL JAVA LAB TESTS: PASS`. If it fails, send only the redacted error summary; no credentials or full logs. No repo or git operation is performed.

**Limitations:** candidate and rollback use identical JAR bytes; not a proof of old/new binary compatibility, MySQL migration safety, or full systemd rollback. Production use remains prohibited pending audit findings and isolated full systemd tests.
