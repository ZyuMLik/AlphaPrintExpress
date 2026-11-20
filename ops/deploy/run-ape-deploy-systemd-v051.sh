#!/usr/bin/env bash
# APE Deploy 0.5.1: local-only systemd lab. Do not run on production.
set -euo pipefail
[[ $(id -u) -ne 0 ]] || { echo 'STOP: run as normal lab user, not root' >&2; exit 1; }
[[ -f /etc/os-release ]] || exit 1
[[ -f "$HOME/.local/share/ape-v2-dev/mysql.env" && ! -L "$HOME/.local/share/ape-v2-dev/mysql.env" ]] || {
  echo 'STOP: missing LAB MySQL credential file' >&2; exit 1;
}
file="$HOME/.local/share/ape-v2-dev/mysql.env"
[[ $(stat -c %u "$file") -eq $(id -u) ]] || { echo 'STOP: LAB credentials not owned by user' >&2; exit 1; }
# Reuse known LOCAL synthetic credentials; do not echo their contents.
set -a
# shellcheck disable=SC1090
source "$file"
set +a
LAB_DB_USERNAME="${SPRING_DATASOURCE_USERNAME:-${APE_V2_DB_USERNAME:-${APE_V2_DB_USER:-${MYSQL_USER:-${DB_USER:-}}}}}"
LAB_DB_PASSWORD="${SPRING_DATASOURCE_PASSWORD:-${APE_V2_DB_PASSWORD:-${MYSQL_PASSWORD:-${DB_PASSWORD:-}}}}"
[[ -n "$LAB_DB_USERNAME" && -n "$LAB_DB_PASSWORD" ]] || { echo 'STOP: lab credentials not found' >&2; exit 1; }
export LAB_DB_USERNAME LAB_DB_PASSWORD
exec python3 "$(dirname "$(realpath -e "$0")")/test-ape-deploy-systemd-v051.py"
