# APE Deploy 0.4.1 — diagnostika laboratornogo zapuska

This is a local-only diagnostic copy of the 0.4 harness. It never starts/stops
systemd, touches APE on 8088/8089, connects to VPS or writes to the DB.
It uses the same lab credentials mapping and 127.0.0.1:13309/ape_v2_dev.

Run: `bash ops/deploy/run-ape-deploy-java-diag.sh`.

On failure: prints Java exit/running status, HTTP status for /papers and
/api/paperLogs, stylesheet check, exception *class names* and limited
error categories. The underlying full Java log is removed with the temporary
lab directory and is never printed (to avoid leaking secrets). If no specific
cause emerges, manual controlled debug is next. Do not forward raw java logs.

If it succeeds, the previous failure was transient; further tests are still
required. This is not a production deploy tool.
