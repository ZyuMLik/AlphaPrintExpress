#!/usr/bin/env bash
# This runner deliberately refuses to operate outside LOCAL VM / synthetic DB.
set -euo pipefail
[[ $(id -u) -ne 0 ]] || { echo 'STOP: run as normal user' >&2; exit 1; }
case "${1:---run}" in
  --run)
    [[ $# -le 1 ]] || { echo 'STOP: invalid arguments' >&2; exit 1; }
    source_file="$HOME/.local/share/ape-v2-dev/mysql.env"
    [[ -f $source_file && ! -L $source_file && $(stat -c %u "$source_file") == $(id -u) ]] || {
      echo 'STOP: private LAB MySQL settings not found' >&2; exit 1;
    }
    set -a
    # shellcheck disable=SC1090
    source "$source_file"
    set +a
    LAB_DB_USERNAME="${SPRING_DATASOURCE_USERNAME:-${APE_V2_DB_USERNAME:-${APE_V2_DB_USER:-${MYSQL_USER:-${DB_USER:-}}}}}"
    LAB_DB_PASSWORD="${SPRING_DATASOURCE_PASSWORD:-${APE_V2_DB_PASSWORD:-${MYSQL_PASSWORD:-${DB_PASSWORD:-}}}}"
    [[ -n $LAB_DB_USERNAME && -n $LAB_DB_PASSWORD ]] || { echo 'STOP: credentials missing' >&2; exit 1; }
    export LAB_DB_USERNAME LAB_DB_PASSWORD
    exec python3 "$(dirname "$(realpath -e "$0")")/ape-deploy-v07-lab.py" --run
    ;;
  --status|--recover|--cleanup)
    [[ $# -eq 1 ]] || exit 1
    exec python3 "$(dirname "$(realpath -e "$0")")/ape-deploy-v07-lab.py" "$1"
    ;;
  *) echo 'Usage: run-ape-deploy-v07.sh [--run|--status|--recover|--cleanup]' >&2; exit 1 ;;
esac
