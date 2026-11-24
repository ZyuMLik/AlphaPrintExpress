#!/bin/bash
set -euo pipefail
[[ $EUID != 0 && $# -gt 0 ]] || { echo 'Run as the lab VM user with an explicit mode' >&2; exit 1; }

case "$1" in
  --run|--status|--recover|--cleanup|--check-mysql-client) action=${1#--} ;;
  *)
    echo 'Usage: --run --sha256 HASH [--base-sha256 HASH] --db-uuid UUID | --status | --recover | --cleanup | --check-mysql-client' >&2
    exit 1
    ;;
esac
shift
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
exec /usr/bin/python3 -I "$here/ape-deploy-v08-lab.py" "$action" "$@"
