#!/bin/bash
# Install an audited copy as root:root under /usr/local/libexec on the lab VM only.
set -euo pipefail
export PATH=/usr/bin:/bin LC_ALL=C
unset DBUS_SYSTEM_BUS_ADDRESS SYSTEMD_BUS_ADDRESS SYSTEMD_HOST SYSTEMD_MACHINE SYSTEMD_UNIT_PATH
umask 077
die() { printf 'STOP: %s\n' "$1" >&2; exit 1; }

[[ $EUID == 0 && ${SUDO_UID:-} =~ ^[1-9][0-9]*$ && $# -ge 1 ]] || die 'expected sudo from a lab user'
[[ $0 == /usr/local/libexec/ape-deploy-v08-control && ! -L $0 &&
   $(stat -c '%u:%a' -- "$0") == 0:755 ]] || die 'expected installed root-owned helper'

action=$1
record=$(getent passwd "$SUDO_UID")
IFS=: read -r username _ uid _ _ home _ <<< "$record"
[[ $uid == "$SUDO_UID" && $username =~ ^[a-z_][a-z0-9_-]*$ &&
   $home == "/home/$username" ]] || die 'invalid lab owner'

unit=ape-deploy-lab-v08.service
description="APE Deploy v08 lab UID $uid"
root="$home/.local/state/ape-deploy-v08-lab"

system() {
  /usr/bin/timeout -k 2s 30s /bin/systemctl "$@"
}
unit_property() {
  system show "$unit" --no-pager -p "$1" --value
}
owned_unit() {
  [[ $(unit_property LoadState) == loaded &&
     $(unit_property Transient) == yes &&
     $(unit_property Description) == "$description" &&
     $(unit_property User) == "$username" &&
     -z $(unit_property DropInPaths) ]]
}

case "$action" in
  start)
    [[ $# == 3 ]] || die 'invalid start arguments'
    slot=$2
    sha=$3
    [[ $slot =~ ^(base|good|broken)$ && $sha =~ ^[0-9a-f]{64}$ ]] || die 'invalid release'
    [[ -d $root && ! -L $root && $(realpath -e -- "$root") == "$root" &&
       $(stat -c '%u:%a' -- "$root") == "$uid:700" ]] || die 'invalid lab root'
    load=$(unit_property LoadState) || [[ $load == not-found ]] || die 'cannot inspect lab unit'
    if [[ $load != not-found ]]; then
      if owned_unit; then
        [[ $(unit_property MainPID) == 0 || $(unit_property LoadState) == not-found ]] ||
          die 'lab process still exists'
        system reset-failed "$unit" || [[ $(unit_property LoadState) == not-found ]]
      else
        [[ $(unit_property LoadState) == not-found ]] || die 'refusing to reuse a foreign unit'
      fi
      for _ in {1..20}; do
        [[ $(unit_property LoadState) != not-found ]] || break
        sleep 0.1
      done
      [[ $(unit_property LoadState) == not-found ]] || die 'previous transient unit was not collected'
    fi
    # The unit is transient. No daemon-reload or changes to other units.
    /usr/bin/timeout -k 2s 30s /bin/systemd-run \
      --unit="$unit" --description="$description" --uid="$username" \
      --property=Type=simple --property=Restart=no --property=KillMode=control-group \
      --property=CollectMode=inactive-or-failed \
      --property=TimeoutStopSec=15s --property=NoNewPrivileges=yes \
      --property=ProtectSystem=strict --property=ProtectHome=read-only --property=PrivateTmp=yes \
      --property=RestrictAddressFamilies='AF_UNIX AF_INET' \
      --property=IPAddressDeny=any --property=IPAddressAllow=127.0.0.1/32 \
      --property=LimitCORE=0 --property=WorkingDirectory=/tmp \
      --property=StandardOutput=null --property=StandardError=journal \
      /usr/bin/python3 -I "$root/launcher.py" launch "$slot" "$sha"
    ;;
  stop)
    [[ $# == 1 ]] || die 'invalid stop arguments'
    load=$(unit_property LoadState) || [[ $load == not-found ]] || die 'cannot inspect lab unit'
    if [[ $load != not-found ]]; then
      if owned_unit; then
        system stop "$unit" || [[ $(unit_property LoadState) == not-found ]]
      else
        [[ $(unit_property LoadState) == not-found ]] || die 'refusing to stop a foreign unit'
      fi
    fi
    ;;
  term-java|kill-java)
    [[ $# == 1 ]] || die 'invalid signal arguments'
    owned_unit || die 'refusing to signal a foreign unit'
    sig=TERM
    [[ $action != kill-java ]] || sig=KILL
    system kill --kill-who=main --signal="$sig" "$unit"
    ;;
  *) die 'unknown lab action' ;;
esac
