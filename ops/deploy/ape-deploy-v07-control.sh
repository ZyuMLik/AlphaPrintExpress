#!/usr/bin/env bash
# ROOT-only helper for one LOCAL transient systemd lab unit. NOT for production.
set -euo pipefail
[[ $(id -u) -eq 0 && $# -eq 3 ]] || { echo 'STOP: invalid invocation' >&2; exit 1; }
action=$1
root=$2
username=$3
unit=ape-deploy-lab-v07.service
unitfile=/run/systemd/system/$unit
[[ $username =~ ^[a-z_][a-z0-9_-]*$ && $username != root ]] || { echo 'STOP: bad user' >&2; exit 1; }
[[ $root == "/home/$username/.local/state/ape-deploy-v07-lab" ]] || { echo 'STOP: unexpected lab root' >&2; exit 1; }
[[ -d $root && ! -L $root && $(realpath -e -- "$root") == "$root" ]] || { echo 'STOP: invalid lab directory' >&2; exit 1; }
[[ $(stat -c %U "$root") == "$username" && $(stat -c %a "$root") == 700 ]] || { echo 'STOP: wrong owner/mode' >&2; exit 1; }
marker="# APE_DEPLOY_LAB_V07 $root $username"
case "$action" in
  setup)
    [[ ! -e $unitfile && ! -L $unitfile ]] || { echo 'STOP: unit already exists' >&2; exit 1; }
    [[ -f $root/lab.json && ! -L $root/lab.json && -f $root/launch.py && ! -L $root/launch.py ]] || { echo 'STOP: config not found' >&2; exit 1; }
    cat > "$unitfile" <<UNIT
$marker
[Unit]
Description=APE Deploy v0.7 isolated Java + systemd test
After=network.target
[Service]
Type=simple
User=$username
WorkingDirectory=$root
ExecStart=/usr/bin/python3 $root/launch.py $root
Restart=no
KillMode=control-group
TimeoutStopSec=20s
NoNewPrivileges=yes
[Install]
WantedBy=multi-user.target
UNIT
    chmod 644 "$unitfile"
    systemctl daemon-reload
    echo 'ISOLATED SYSTEMD UNIT: PREPARED'
    ;;
  start|stop|teardown)
    [[ -f $unitfile && ! -L $unitfile ]] || { echo 'STOP: unit absent' >&2; exit 1; }
    [[ $(head -n 1 "$unitfile") == "$marker" ]] || { echo 'STOP: unit marker mismatch' >&2; exit 1; }
    case "$action" in
      start) systemctl start "$unit" ;;
      stop) systemctl stop "$unit" ;;
      teardown)
        systemctl stop "$unit" || true
        [[ $(systemctl show "$unit" -p MainPID --value) == 0 ]] || { echo 'STOP: service still running' >&2; exit 1; }
        rm -- "$unitfile"
        systemctl daemon-reload
        echo 'ISOLATED SYSTEMD UNIT: REMOVED'
        ;;
    esac
    ;;
  *) echo 'STOP: unknown action' >&2; exit 1 ;;
esac
