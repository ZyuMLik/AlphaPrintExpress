#!/usr/bin/env bash
# Tests the release verification locally; no network or services are touched.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
bash -n ape-deploy.sh
bash -n test-ape-deploy.sh
fake=$(mktemp -d)
trap 'rm -rf -- "$fake"' EXIT
python3 - "$fake/candidate.jar" <<'PY'
import sys
import zipfile
with zipfile.ZipFile(sys.argv[1], 'w') as f:
    f.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nImplementation-Version: 1.5.1\n')
    f.writestr('BOOT-INF/classes/templates/papers/v2/index.html', 'test')
    f.writestr('BOOT-INF/classes/static/css/papers-v2.css', 'test')
PY
hash=$(sha256sum "$fake/candidate.jar" | awk '{print $1}')
bash ./ape-deploy.sh --check-jar "$fake/candidate.jar" "$hash"
if bash ./ape-deploy.sh --check-jar "$fake/candidate.jar" "$(printf '0%.0s' {1..64})" >/dev/null 2>&1; then
  echo 'FAIL: an incorrect SHA256 was accepted'; exit 1
fi
if bash ./ape-deploy.sh --deploy >/dev/null 2>&1; then
  echo 'FAIL: deployment mode unexpectedly allowed'; exit 1
fi
echo 'LOCAL PROTOTYPE TESTS: PASS'
