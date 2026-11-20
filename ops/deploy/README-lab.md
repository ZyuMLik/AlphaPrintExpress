# APE Deploy — iteration 0.2: synthetic cutover rehearsal

This addition is deliberately **LAB-ONLY**. It does not implement production deployment. The original `ape-deploy.sh` remains unchanged and still refuses `--deploy`.

## Contents
- `ape-deploy-lab.sh`: local-only simulated atomic link switch, SHA-256 verification, lock, fake readiness, and recovery to last healthy JAR.
- `test-ape-deploy-lab.sh`: synthetic pass/fail scenarios, bad-checksum refusal and production-path refusal. It creates only a temporary `/tmp/ape-deploy-lab-XXXXXX` fixture and cleans up.
- `README-lab.md`: this file.

## Install with existing 0.1
From the APE repo:

```sh
unzip -n /path/to/ape-deploy-v0.2-lab.zip 'ape-deploy-lab.sh' 'test-ape-deploy-lab.sh' 'README-lab.md' -d ops/deploy/
bash ops/deploy/test-ape-deploy-lab.sh
```

Do **not** run with sudo. No network, MySQL, SSH, systemd, Java or production paths are contacted. A fake health file marks which candidate versions count as healthy; it does not prove real Spring Boot readiness.

## Still required before a real deployment script
- Reusable service operations with isolated shell command shims; refusal for schema migrations and schema incompatibility.
- Secure backup, disk capacity, exclusive lock, atomic deployment and robust startup wait; compare full HTTPS availability and API auth statuses.
- Verification of rollback on the actual isolated Spring Boot + MySQL fixture, including failure modes and production-like `systemd` behavior.
- Security review and operator-approved first production use, never an automatic live DB restore.
