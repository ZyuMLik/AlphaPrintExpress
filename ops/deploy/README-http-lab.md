# APE Deploy 0.3 — controlled local HTTP/process testing

**LAB ONLY.** This stage adds a real loopback HTTP server process and process lifecycle checks, but **not** Java, Spring Boot, systemd, real MySQL, production HTTP or actual deployment.

New files:
- `ape-http-fixture.py` — a deliberately fake minimal HTTP application on **127.0.0.1** with `/papers` and `/api/paperLogs` routes. Its behavior depends on the synthetic JAR's version.
- `test-ape-deploy-http.py` — starts/stops the fake process and rehearses atomic symlink switching, SHA-256 checking, ready probes, 401 on protected API, rollback after HTTP 503, rollback after process crash, refusal of a declared schema-changing release and bad checksum. It cleans up after itself.

The existing `ape-deploy.sh` still **has no production --deploy command**. `ape-deploy-lab.sh` from 0.2 is unchanged. Nothing is installed on a VPS.

## Run on the Linux VM (as regular `zyumlik`, no sudo)

```bash
cd ~/Projects/AlphaPrintExpress
unzip -n /media/sf_VM-Exchange/WorkingGPT/APE.it/ape-deploy-v0.3-http-lab.zip -d ops/deploy/
python3 ops/deploy/test-ape-deploy-http.py
```

The script requires Python 3 and only uses standard library. It creates temporary paths under `/tmp/ape-deploy-http-lab-*` and listens on `127.0.0.1` with a random free port. No outgoing HTTP/SSH connection is made and no production paths are modified. It explicitly refuses root execution.

## Before real deployment

This is **not sufficient** to enable live update. Next: test real Spring Boot/JAR with a synthetic MySQL 5.7 clone; build an operator-approved production script with `systemd` health/rollback checks, exclusive lock, backups, and enforced release metadata for schema compatibility. Never automatically restore production DB or automatically rollback to an incompatible JAR.
