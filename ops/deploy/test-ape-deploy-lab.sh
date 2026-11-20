#!/usr/bin/env bash
# Safe fixture-only integration tests. Never contacts any network or service.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
bash -n ape-deploy.sh ape-deploy-lab.sh test-ape-deploy.sh test-ape-deploy-lab.sh
bash ./test-ape-deploy.sh

[[ $(id -u) -ne 0 ]] || { echo 'Run as normal unprivileged Linux VM user' >&2; exit 1; }
tmp=$(mktemp -d /tmp/ape-deploy-lab-XXXXXX)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p -- "$tmp/releases"
: > "$tmp/.ape-deploy-lab"
: > "$tmp/healthy-versions"
python3 - "$tmp" <<'PY'
from pathlib import Path
import sys, zipfile
p = Path(sys.argv[1])
for v in ('1.5.0', '1.5.1', '1.5.2'):
    with zipfile.ZipFile(str(p / ('candidate-' + v + '.jar')), 'w') as z:
        z.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nImplementation-Version: ' + v + '\n')
        z.writestr('BOOT-INF/classes/templates/papers/v2/index.html', 'test')
        z.writestr('BOOT-INF/classes/static/css/papers-v2.css', 'test')
PY
cp -- "$tmp/candidate-1.5.0.jar" "$tmp/releases/ape-1.5.0.jar"
ln -s -- "$tmp/releases/ape-1.5.0.jar" "$tmp/ape.jar"
printf '%s\n' 'ape-1.5.0.jar' 'ape-1.5.1.jar' > "$tmp/healthy-versions"
run_lab() {
  local ver=$1 sha
  sha=$(sha256sum "$tmp/candidate-$ver.jar" | awk '{print $1}')
  bash ./ape-deploy-lab.sh --lab-deploy "$tmp" "$tmp/candidate-$ver.jar" "$sha"
}

printf '=== SIMULATED SUCCESS ===\n'
run_lab 1.5.1
[[ $(readlink -f "$tmp/ape.jar") == "$tmp/releases/ape-1.5.1.jar" ]]
echo 'LAB SUCCESS SCENARIO: PASS'

printf '=== SIMULATED STARTUP FAILURE AND ROLLBACK ===\n'
if run_lab 1.5.2 > "$tmp/failure.log" 2>&1; then
  echo 'FAIL: simulated broken release unexpectedly succeeded'; exit 1
fi
grep -Fq 'LAB ROLLBACK: PASS' "$tmp/failure.log"
[[ $(readlink -f "$tmp/ape.jar") == "$tmp/releases/ape-1.5.1.jar" ]]
cat "$tmp/failure.log"
echo 'LAB FAILED STARTUP ROLLBACK: PASS'

printf '=== SIMULATED BAD CHECKSUM ===\n'
if bash ./ape-deploy-lab.sh --lab-deploy "$tmp" "$tmp/candidate-1.5.2.jar" "$(printf '%064d' 0)" > /dev/null 2>&1; then
  echo 'FAIL: bad checksum passed'; exit 1
fi
[[ $(readlink -f "$tmp/ape.jar") == "$tmp/releases/ape-1.5.1.jar" ]]
echo 'LAB BAD CHECKSUM: PASS'

printf '=== SIMULATED PROD-PATH REFUSAL ===\n'
if bash ./ape-deploy-lab.sh --lab-deploy /opt/ape "$tmp/candidate-1.5.2.jar" "$(printf '%064d' 0)" > /dev/null 2>&1; then
  echo 'FAIL: production path accepted'; exit 1
fi
echo 'LAB PROD PATH REFUSAL: PASS'
echo 'ALL LAB DEPLOY TESTS: PASS'
