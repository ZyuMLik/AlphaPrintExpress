#!/usr/bin/env bash
# APE Deploy 0.4.2 — local test only. Never connects to a VPS.
set -euo pipefail
[[ $(id -u) -ne 0 ]] || { echo 'STOP: run as the regular lab user, not root' >&2; exit 1; }
file="$HOME/.local/share/ape-v2-dev/mysql.env"
[[ -f "$file" && ! -L "$file" && -r "$file" ]] || { echo 'STOP: laboratory mysql.env not found' >&2; exit 1; }
[[ $(stat -c %u "$file") -eq $(id -u) ]] || { echo 'STOP: unexpected owner of laboratory mysql.env' >&2; exit 1; }
# Same trusted local credential source used by start-ape-lab.sh. Never print its values.
set -a
# shellcheck disable=SC1090
source "$file"
set +a
LAB_DB_USERNAME="${SPRING_DATASOURCE_USERNAME:-${APE_V2_DB_USERNAME:-${APE_V2_DB_USER:-${MYSQL_USER:-${DB_USER:-}}}}}"
LAB_DB_PASSWORD="${SPRING_DATASOURCE_PASSWORD:-${APE_V2_DB_PASSWORD:-${MYSQL_PASSWORD:-${DB_PASSWORD:-}}}}"
[[ -n "$LAB_DB_USERNAME" && -n "$LAB_DB_PASSWORD" ]] || {
  echo 'STOP: could not map database credentials from the LAB env file.' >&2
  echo 'Inspect only variable NAMES in start-ape-lab.sh; do not paste any secrets.' >&2
  exit 1
}
export LAB_DB_USERNAME LAB_DB_PASSWORD
# The Python test unconditionally supplies its own localhost datasource URL.
exec python3 "$(dirname "$(realpath -e "$0")")/test-ape-deploy-java-v042.py" "$@"
