#!/usr/bin/env bash
# APE Deploy — local-first prototype. Does NOT deploy.
set -euo pipefail

usage() {
  cat <<'TEXT'
APE Deploy — safe first iteration
  bash ape-deploy.sh --check-jar /path/to/AlphaPrintExpress-VERSION.jar SHA256
      Verify a candidate JAR locally; does not contact the VPS.
  bash ape-deploy.sh --check-production
      Read-only check of current VPS services, network and release.
  bash ape-deploy.sh --help

This prototype intentionally has no --deploy mode. No commits, remote changes,
services restarts, backups, migrations or database writes are performed.
TEXT
}

fail() { printf 'STOP: %s\n' "$*" >&2; exit 1; }

check_jar() {
  local jar=${1:?Missing JAR} want=${2:?Missing SHA256} got
  [[ -f "$jar" && -s "$jar" && ! -L "$jar" ]] || fail 'JAR is absent, empty or a symlink'
  [[ "$want" =~ ^[a-fA-F0-9]{64}$ ]] || fail 'Expected SHA256 must contain 64 hexadecimal characters'
  got=$(sha256sum -- "$jar" | awk '{print $1}')
  [[ "${got,,}" == "${want,,}" ]] || fail 'SHA256 mismatch'
  python3 - "$jar" <<'PY'
import re
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as f:
    manifest = f.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
    match = re.search(r'^Implementation-Version:\s*([^\r\n]+)', manifest, re.M)
    if not match:
        raise SystemExit('STOP: missing Implementation-Version in MANIFEST')
    version = match.group(1).strip()
    if not re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+(?:[-.][A-Za-z0-9.-]+)?', version):
        raise SystemExit('STOP: unexpected application version')
    required = (
        'BOOT-INF/classes/templates/papers/v2/index.html',
        'BOOT-INF/classes/static/css/papers-v2.css',
    )
    names = set(f.namelist())
    missing = [p for p in required if p not in names]
    if missing:
        raise SystemExit('STOP: missing release resources: ' + ', '.join(missing))
    print('Implementation-Version:', version)
print('JAR INTEGRITY: PASS')
PY
}

check_production() {
  [[ "$(id -u)" -eq 0 ]] || fail 'Run read-only server check as root on the VPS'
  for app in systemctl readlink ss curl; do
    command -v "$app" >/dev/null || fail "Missing program: $app"
  done
  [[ "$(systemctl is-active ape.service)" == active ]] || fail 'APE is not active'
  [[ "$(systemctl is-active caddy.service)" == active ]] || fail 'Caddy is not active'
  [[ "$(systemctl is-enabled ape.service)" == enabled ]] || fail 'APE autostart disabled'
  [[ "$(systemctl is-enabled caddy.service)" == enabled ]] || fail 'Caddy autostart disabled'
  [[ -L /opt/ape/ape.jar ]] || fail 'Expected /opt/ape/ape.jar symlink'
  local active
  active=$(readlink -f /opt/ape/ape.jar)
  [[ "$active" == /opt/ape/releases/ape-*.jar && -s "$active" ]] || fail 'Invalid active JAR'

  # localhost is enough here: old curl on Ubuntu 18.04 can fail TLS locally.
  local html
  html=$(mktemp)
  trap "rm -f -- '$html'" EXIT
  curl --noproxy '*' --fail --silent --show-error --max-time 10 \
    -o "$html" http://127.0.0.1:8088/papers || fail 'APE local health request failed'
  grep -Fq 'papers-v2.css' "$html" || fail 'Papers v2 not found'

  # Both bracketed IPv4-mapped and regular IPv4 loopback are accepted.
  local socket
  socket=$(ss -H -ltn '( sport = :8088 )')
  [[ $(printf '%s\n' "$socket" | wc -l) -eq 1 ]] || fail 'Unexpected listener count'
  printf '%s\n' "$socket" | grep -Eq '(\[::ffff:127\.0\.0\.1\]|127\.0\.0\.1):8088[[:space:]]' || \
    fail 'APE is exposed beyond loopback'

  printf 'Active release: %s\n' "$active"
  printf 'APE / Caddy: active and enabled\n'
  printf 'Local Papers v2: PASS\n'
  printf 'Loopback 8088: PASS\n'
  printf 'PRODUCTION PREFLIGHT: PASS (READ ONLY)\n'
}

case "${1:---help}" in
  --help|-h) usage ;;
  --check-jar)
    [[ $# -eq 3 ]] || fail 'Usage: --check-jar JAR SHA256'
    check_jar "$2" "$3" ;;
  --check-production)
    [[ $# -eq 1 ]] || fail 'Usage: --check-production'
    check_production ;;
  *) fail 'Unknown mode. This prototype does not deploy. Try --help' ;;
esac
