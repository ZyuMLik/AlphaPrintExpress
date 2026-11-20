#!/usr/bin/env bash
# APE Deploy 0.2 — lab-only atomic release switch and simulated rollback.
# Refuses root, live paths, or deployment outside a uniquely named /tmp fixture.
set -euo pipefail

fail() { printf 'STOP: %s\n' "$*" >&2; exit 1; }
usage() {
  cat <<'HELP'
APE Deploy LAB 0.2 — never connects to or changes the production VPS.
Usage: bash ape-deploy-lab.sh --lab-deploy /tmp/ape-deploy-lab-XXXXXX CANDIDATE.jar EXPECTED_SHA256
The lab directory must contain .ape-deploy-lab, releases/, ape.jar symlink,
and healthy-versions (names of JARs considered healthy in this simulation).
No actual Java process, MySQL, Caddy, or systemd is started or stopped.
HELP
}

version_of() {
  python3 - "$1" <<'PY'
import re, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    m = z.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
    match = re.search(r'^Implementation-Version:\s*([^\r\n]+)', m, re.M)
    if not match: raise SystemExit('STOP: No version')
    value = match.group(1).strip()
    if not re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+(?:[-.][A-Za-z0-9.-]+)?', value):
        raise SystemExit('STOP: Unsafe version')
    print(value)
PY
}

verify_candidate() {
  local file=$1 sha=$2 got
  [[ -f "$file" && -s "$file" && ! -L "$file" ]] || fail 'Invalid candidate JAR'
  [[ "$sha" =~ ^[a-fA-F0-9]{64}$ ]] || fail 'Invalid SHA256 format'
  got=$(sha256sum -- "$file" | awk '{print $1}')
  [[ "${got,,}" == "${sha,,}" ]] || fail 'SHA256 mismatch'
  python3 - "$file" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names = set(z.namelist())
    for name in ('META-INF/MANIFEST.MF',
                 'BOOT-INF/classes/templates/papers/v2/index.html',
                 'BOOT-INF/classes/static/css/papers-v2.css'):
        if name not in names: raise SystemExit('STOP: JAR is missing ' + name)
PY
}

lab_health() {
  # Explicit fake health oracle: only names in healthy-versions are accepted.
  local active
  active=$(readlink -f -- "$root/ape.jar") || return 1
  [[ "$active" == "$root/releases/"*.jar && -s "$active" ]] || return 1
  grep -Fqx -- "${active##*/}" "$root/healthy-versions"
}

lab_deploy() {
  [[ "$(id -u)" -ne 0 ]] || fail 'LAB refuses to run as root'
  local requested=$1 candidate=$2 sha=$3 old version new staged next rc
  [[ -d "$requested" && ! -L "$requested" ]] || fail 'Lab directory must exist'
  root=$(realpath -e -- "$requested")
  [[ "$root" =~ ^/tmp/ape-deploy-lab-[A-Za-z0-9]+$ ]] || fail 'Only /tmp lab fixture paths allowed'
  [[ -f "$root/.ape-deploy-lab" && ! -L "$root/.ape-deploy-lab" ]] || fail 'Missing lab-only marker'
  [[ -d "$root/releases" && ! -L "$root/releases" && -L "$root/ape.jar" ]] || fail 'Invalid lab release layout'
  [[ -f "$root/healthy-versions" && ! -L "$root/healthy-versions" ]] || fail 'Missing fake health oracle'
  [[ -O "$root" && -O "$root/releases" && -O "$root/healthy-versions" ]] || fail 'Lab fixture owner mismatch'
  [[ -f "$candidate" ]] || fail 'Missing candidate'
  verify_candidate "$candidate" "$sha"
  version=$(version_of "$candidate")
  new="$root/releases/ape-$version.jar"
  [[ ! -e "$new" && ! -L "$new" ]] || fail 'Release already staged — no overwrite allowed'
  old=$(readlink -f -- "$root/ape.jar") || fail 'Broken current link'
  [[ "$old" == "$root/releases/"*.jar && -s "$old" ]] || fail 'Unexpected current JAR'
  [[ "$new" != "$old" ]] || fail 'Candidate is already active'
  lab_health || fail 'Previous release is not healthy; do not deploy'

  exec 9>"$root/.deploy.lock"
  flock -n 9 || fail 'Another lab deployment holds the lock'
  # Re-check after acquiring the lock.
  [[ "$(readlink -f -- "$root/ape.jar")" == "$old" ]] || fail 'Active release changed unexpectedly'
  staged="$root/releases/.ape-new-$$"
  next="$root/.ape.jar.next.$$"
  [[ ! -e "$staged" && ! -L "$staged" && ! -e "$next" && ! -L "$next" ]] || fail 'Temporary path collision'
  local switched=0 success=0
  recover() {
    rc=$?
    trap - EXIT
    rm -f -- "$staged" "$next"
    if (( switched == 1 && success == 0 )); then
      echo 'LAB HEALTH FAILED — atomic JAR rollback'
      ln -s -- "$old" "$next"
      mv -Tf -- "$next" "$root/ape.jar"
      if ! lab_health; then
        echo 'CRITICAL: lab rollback did not restore healthy release' >&2
        exit 2
      fi
      echo 'LAB ROLLBACK: PASS'
    fi
    exit "$rc"
  }
  trap recover EXIT

  install -m 640 -- "$candidate" "$staged"
  [[ "$(sha256sum -- "$staged" | awk '{print $1}')" == "${sha,,}" ]] || fail 'Staged JAR checksum mismatch'
  mv -T -- "$staged" "$new"
  ln -s -- "$new" "$next"
  mv -Tf -- "$next" "$root/ape.jar"
  switched=1
  echo "LAB SWITCH: ${old##*/} -> ${new##*/}"
  lab_health || fail 'Simulated startup failed'
  [[ "$(readlink -f -- "$root/ape.jar")" == "$new" ]] || fail 'New release link changed'
  success=1
  trap - EXIT
  echo 'LAB DEPLOY: PASS'
}

case "${1:---help}" in
  --help|-h) usage ;;
  --lab-deploy) [[ $# == 4 ]] || fail 'Usage: --lab-deploy ROOT JAR SHA256'; lab_deploy "$2" "$3" "$4" ;;
  *) fail 'No production deployment mode exists in this lab script' ;;
esac
