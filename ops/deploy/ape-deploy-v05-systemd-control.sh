#!/usr/bin/env bash
# Restricted LOCAL systemd control for APE Deploy 0.5 LAB. Never touches ape.service.
set -euo pipefail
[[ $(id -u) -eq 0 ]] || { echo 'STOP: control must run via sudo' >&2; exit 1; }
[[ $# -eq 3 ]] || { echo 'Usage: control ACTION LABDIR USER' >&2; exit 1; }
action=$1
root=$2
username=$3
unit=ape-deploy-lab-v05.service
unitfile=/run/systemd/system/$unit
[[ $root =~ ^/tmp/ape-deploy-systemd-lab-[A-Za-z0-9_-]+$ ]] || { echo 'STOP: not a lab path' >&2; exit 1; }
[[ $username =~ ^[a-z_][a-z0-9_-]*$ && $username != root ]] || { echo 'STOP: invalid lab user' >&2; exit 1; }
[[ -d $root && ! -L $root && $(realpath -e -- "$root") == "$root" ]] || { echo 'STOP: unsafe lab directory' >&2; exit 1; }
[[ $(stat -c %U "$root") == "$username" && $(stat -c %a "$root") == 700 ]] || { echo 'STOP: lab directory owner/mode mismatch' >&2; exit 1; }
marker="# APE_DEPLOY_LAB_V05 $root $username"
case "$action" in
  setup)
    [[ ! -e $unitfile && ! -L $unitfile ]] || { echo 'STOP: lab service already exists; manual review required' >&2; exit 1; }
    [[ -f $root/lab.env && ! -L $root/lab.env ]] || { echo 'STOP: missing private lab env' >&2; exit 1; }
    cat > "$unitfile" <<UNIT
$marker
[Unit]
Description=APE Deploy 0.5 isolated LAB only
After=network.target
[Service]
Type=simple
User=$username
WorkingDirectory=$root
EnvironmentFile=$root/lab.env
ExecStart=/usr/bin/java -Xmx384m -jar $root/current/ape.jar --server.address=127.0.0.1 --server.port=18089 --spring.config.additional-location=file:$root/current/application.properties --spring.jpa.hibernate.ddl-auto=validate --spring.sql.init.mode=never --spring.flyway.enabled=false --ape.papers.write-mode=protected --ape.papers.protected-editor.enabled=true --ape.papers.protected-editor.legacy-writers-drained=true
Restart=no
KillMode=control-group
TimeoutStopSec=20s
NoNewPrivileges=yes
[Install]
WantedBy=multi-user.target
UNIT
    chmod 644 "$unitfile"
    systemctl daemon-reload
    echo 'ISOLATED UNIT: PREPARED'
    ;;
  start|stop|status|teardown)
    [[ -f $unitfile && ! -L $unitfile ]] || { echo 'STOP: lab unit not found' >&2; exit 1; }
    [[ $(head -n 1 "$unitfile") == "$marker" ]] || { echo 'STOP: refusing to control unknown unit' >&2; exit 1; }
    case "$action" in
      start) systemctl start "$unit" ;;
      stop) systemctl stop "$unit" ;;
      status) systemctl show "$unit" -p ActiveState -p MainPID --no-pager ;;
      teardown)
        systemctl stop "$unit" || true
        [[ $(systemctl show "$unit" -p MainPID --value) == 0 ]] || { echo 'STOP: lab Java still running' >&2; exit 1; }
        rm -- "$unitfile"
        systemctl daemon-reload
        echo 'ISOLATED UNIT: REMOVED'
        ;;
    esac
    ;;
  *) echo 'STOP: unknown control action' >&2; exit 1 ;;
esac
