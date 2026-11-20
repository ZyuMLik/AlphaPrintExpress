# APE Deploy 0.4 — real Java lab (not production deployment)

**Only local Linux VM. No `sudo`, no SSH and no production server.**

This adds a test of real APE Spring Boot 1.5.0 with the existing synthetic
MySQL 5.7 on `127.0.0.1:13309/ape_v2_dev` and a fresh Java process bound to
`127.0.0.1:18089`. The existing APE processes on 8088 and 8089 are neither
stopped nor reconfigured. No deployment daemon, systemd service or VPS is
modified. The candidate binaries are **three copies of the exact same JAR**;
this rehearses process lifecycle and rollback only, not a real code change.

Test sequence: original release startup and HTTP check, atomic switch to an
identical healthy JAR, deliberately invalid `ape.papers.view-mode` on the
candidate, failure detected, atomic rollback to last healthy symlink, previous
Java starts again. HTTP checks expect /papers=200 with papers-v2.css and
/api/paperLogs=401 or 302. All test Java processes and copies are cleaned.

The test config explicitly sets `spring.jpa.hibernate.ddl-auto=validate`,
`spring.sql.init.mode=never`, `spring.flyway.enabled=false`; it never sends
write requests, never runs MySQL migrations, and unconditionally pins the JDBC
address to the local synthetic MySQL. Still, start the test only if your
synthetic DB is disposable and you have verified 8089 is your **lab** instance.

## Running

1. Keep your existing laboratory 8089 and Docker MySQL `ape-v2-dev57` running.
2. Unzip this archive into `ops/deploy/` (use `unzip -n`).
3. Run as regular user `zyumlik`:

```bash
bash ops/deploy/run-ape-deploy-java-lab.sh
```

The runner uses the same **local** `.local/share/ape-v2-dev/mysql.env` file as
the established lab start script. It doesn't print secrets. If the credentials
have different variable names, it stops before launching and asks you to
inspect **names only**, not reveal values.

Expected success:

```
REAL JAVA INITIAL HEALTH: PASS
REAL JAVA HEALTHY SWITCH: PASS
REAL JAVA BAD CANDIDATE: DETECTED
REAL JAVA ROLLBACK: PASS
ORIGINAL LAB APE UNTOUCHED: PASS
ALL REAL JAVA LAB TESTS: PASS
LAB JAVA PROCESSES AND FILES: CLEANED
```

## Important limits

This does not use `systemd`; a failed application may require manual operator
intervention in production. It has NO production `--deploy` command and does
not prove cross-version schema compatibility, rollback safety for a live DB,
concurrent writer draining, safe production backups, or proper deployment
service account permissions. Those are mandatory before enabling production
updates. The injection fails due to a deliberately invalid application config,
not because a broken Spring Boot JAR is deployed.
