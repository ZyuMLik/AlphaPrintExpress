# APE Deploy — iteration 0.1 (local-first)

This first package is a **safe foundation**, NOT a finished deploy tool.

## Included

- `ape-deploy.sh --check-jar FILE SHA256`: verifies SHA-256, JAR manifest and essential Papers v2 resources **locally**.
- `ape-deploy.sh --check-production`: **read-only** checks on the VPS itself (requires root); checks APE, Caddy, symlink, local page and loopback 8088.
- `test-ape-deploy.sh`: synthetic local verification (no VPS).

## First run on APE.it (local Linux VM)

Copy both `.sh` files to `~/Projects/AlphaPrintExpress/ops/deploy/`, then:

```bash
cd ~/Projects/AlphaPrintExpress
bash ops/deploy/test-ape-deploy.sh
sha256sum target/AlphaPrintExpress-1.5.0.jar
bash ops/deploy/ape-deploy.sh --check-jar target/AlphaPrintExpress-1.5.0.jar SHA256_FROM_PREVIOUS_COMMAND
```

Do not commit or push before review. Read-only production checks need an explicit operator decision; they are not needed for the local test.

## Next development iterations

1. Add an isolated systemd/JAR/curl mock harness to exercise healthy start and failed start with rollback, **without touching production**.
2. Add locked deployment mode, no-schema-migration agreement, fresh backup, atomic symlink, health checks with startup waiting and rollback of **JAR only** where the old JAR is schema/data compatible.
3. Preserve and audit health reports without logging credentials; verify public HTTPS from a remote machine. No automatic database restore or migration.
4. Run independent review and rehearsal with synthetic data before enabling any production deployment.

**Important:** existing historical rollback checklists were written before the November 20 production launch; they are policies and references, not a current release status. After production writes, never restore an older DB dump automatically.
