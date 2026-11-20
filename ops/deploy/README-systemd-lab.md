# APE Deploy v0.5: isolated systemd lab (NOT production ready)

This version tests **real Spring Boot 1.5.0 + synthetic MySQL 5.7 + a real temporary systemd service**, including a successful switch, a deliberately failing candidate (`ape.papers.view-mode=INVALID_LAB_VIEW_MODE`) and a verified rollback. Both working releases contain **identical JAR bytes**, so cross-version/database compatibility remains unproven.

It **does not implement production deploy**. No SSH, no production MySQL, no commands against `ape.service`, `caddy.service`, ports 8088/8089. Temporary unit: `ape-deploy-lab-v05.service` on the local VM only, HTTP `127.0.0.1:18089`, DB `127.0.0.1:13309/ape_v2_dev`. Unit is created in `/run/systemd/system`, uses existing unprivileged Linux account and `Restart=no`; root helper refuses any other unit. It reads *only* lab DB username/password from existing `~/.local/share/ape-v2-dev/mysql.env` and generates its own temporary Remember Me key. Private lab temp files mode 0700/0600; no credentials printed.

**Note:** setup/removal of this dedicated test systemd unit require sudo. The operator should read the scripts first. `sudo` may prompt for the local VM password. Never copy/run this on VPS. Not intended to model an unclean reboot/power cut, disk full, or app migration.

## Run on local VM only

Unzip to `ops/deploy` (without overwriting previous versions), then:

```bash
cd ~/Projects/AlphaPrintExpress
bash -n ops/deploy/run-ape-deploy-systemd-v05.sh
bash -n ops/deploy/ape-deploy-v05-systemd-control.sh
python3 -m py_compile ops/deploy/test-ape-deploy-systemd-v05.py
bash ops/deploy/run-ape-deploy-systemd-v05.sh
```

The test starts/stops only its dedicated temporary unit. It verifies HTTP 200 + Papers v2 resources, checks protected journal returns 401/302, and ensures the original ports are still open. On normal/failing completion it removes unit and temporary JAR copies. If terminated with SIGKILL/power loss, manual cleanup is necessary; **do not run twice blindly**. Inspect:

```bash
systemctl status ape-deploy-lab-v05.service --no-pager
sudo ls -l /run/systemd/system/ape-deploy-lab-v05.service
```

If a stale unit remains, inspect that the first line of its file is `# APE_DEPLOY_LAB_V05 /tmp/ape-deploy-systemd-lab-... YOUR_USER`, then stop it and remove it with the included guarded helper using the *exact* path/user from that first line, e.g.:

```bash
sudo bash ops/deploy/ape-deploy-v05-systemd-control.sh teardown /tmp/ape-deploy-systemd-lab-EXAMPLE "$USER"
```

Only after successful cleanup delete the corresponding temporary directory. **Do not delete or stop `ape.service`.**

## Out of scope before production

Sol's audit remains valid: production-grade preflight, immutable artifact publication under lock, phase journal and crash recovery, strict DB migration policy, readiness bound to the correct MainPID, full app health after rollback, artifact/manifest integrity, off-host backup verification, trust boundaries of HTTPS/proxy, and cross-version MySQL compatibility. Future versions must close these gaps before production deploy.
