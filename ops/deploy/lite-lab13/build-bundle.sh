#!/bin/bash
# shellcheck disable=SC2016
set -euo pipefail
export LC_ALL=C
umask 022
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
[[ $# == 1 && ! -e $1 && ! -L $1 ]] || { echo 'usage: build-bundle.sh NEW_OUTPUT_DIRECTORY' >&2; exit 1; }
mkdir -- "$1"
out=$(cd -- "$1" && pwd)

# Reuse the controller implementation and replace its production entry point.
base=$(sed '/^lite_remote_main() {/,$d' "$here/../ape-deploy-lite-remote.sh")
[[ $(grep -cx 'lite_remote_main() {' "$here/../ape-deploy-lite-remote.sh") == 1 ]]
for anchor in '    lite_wait_healthy || return 1' '    lite_stop || lite_uncertain'; do
    [[ $base == *"$anchor"* ]] || exit 1
done
[[ $(grep -c 'lite_http /api/papers 200' <<< "$base") == 1 ]]
[[ $(grep -Fxc '    approval_revision=$digest' <<< "$base") == 1 ]]
printf '%s\n' "$base" | sed \
    -e '/lite_approval_locked lite_save_state pending || lite_uncertain .cannot persist operation intent/a\    lab_checkpoint after-pending || lite_uncertain "cannot reach checkpoint"' \
    -e '/^    lite_stop || lite_uncertain/a\    lab_checkpoint after-stop || lite_uncertain "cannot reach checkpoint"' \
    -e '/^    chmod 0444 -- "\$staged"/a\    lab_release_access "$(lite_release "$old_version")" "$staged" || lite_die "service cannot read both releases"' \
    -e '/^        lite_stop || lite_uncertain/i\        lab_release_access "$(lite_release "$old_version")" || lite_uncertain "service cannot read previous release"' \
    -e '/^    lite_approval_locked lite_record_health/i\    if [[ $1 == committed ]]; then lab_checkpoint after-candidate-health || return 4; fi' \
    -e 's|lite_http /api/papers 200|lab_release_health "${lab_health_release:-}"|' \
    -e '/^lite_finish() {/a\    local lab_health_release=$2' \
    -e '/^    approval_revision=\$digest/i\    lab_pair_evidence "$evidence" || return 1' \
    -e 's/rc == 124 || rc >= 128/rc == 124 || rc == 125 || rc >= 128/' \
    > "$out/ape-deploy-lite-lab13-remote"
cat "$here/sql-manifest.sh" "$here/guard-functions.sh" >> "$out/ape-deploy-lite-lab13-remote"
cat >> "$out/ape-deploy-lite-lab13-remote" <<'SETTINGS'

lab_settings() {
    LITE_OWNER=0
    LAB_GROUP=0
    LITE_ROOT=/opt/ape-lite-lab13
    LITE_RELEASES=$LITE_ROOT/releases
    LITE_LINK=$LITE_ROOT/ape.jar
    LITE_STATE=$LITE_ROOT/.deploy-lite
    LITE_RECORD=$LITE_STATE/operation
    LITE_LOCK=$LITE_STATE/lock
    LITE_APPROVALS=/etc/ape-lite-lab13/deploy-lite.allowlist
    LITE_APPROVAL_LOCK=/etc/ape-lite-lab13/deploy-lite.allowlist.lock
    LAB_BASELINE=/etc/ape-lite-lab13/baseline
    LAB_CONF=/etc/ape-lite-lab13
    LAB_DB_IDENTITY=/etc/ape-lite-lab13/mysql.identity.tsv
    LAB_RUN=/run/ape-lite-lab13
    LAB_PERMIT=$LAB_RUN/permit
    LAB_RECEIPT=$LAB_RUN/receipt
    LITE_SERVICE_USER=ape-lab13-svc
    LITE_SERVICE_UID=$(id -u "$LITE_SERVICE_USER") && [[ $LITE_SERVICE_UID =~ ^[1-9][0-9]*$ ]] || return 1
    LITE_UNIT=ape-deploy-lite-lab13.service
    LITE_PORT=18089
    LITE_GROUP=/system.slice/ape-deploy-lite-lab13.service
    LITE_PROC_ROOT=/proc
    LITE_BOOT_ID=$(< /proc/sys/kernel/random/boot_id)
    lite_boot_format "$LITE_BOOT_ID" || return 1
    LITE_CGROUP_ROOT=/sys/fs/cgroup/systemd
    LITE_CGROUP_UNIFIED=0
    if [[ -f /sys/fs/cgroup/cgroup.controllers ]]; then
        LITE_CGROUP_ROOT=/sys/fs/cgroup
        LITE_CGROUP_UNIFIED=1
    fi
    LITE_HEALTH_SECONDS=45
    LITE_POLL=1
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
    set -euo pipefail
    export PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C
    umask 077
    unset DBUS_SYSTEM_BUS_ADDRESS SYSTEMD_BUS_ADDRESS SYSTEMD_HOST SYSTEMD_MACHINE SYSTEMD_UNIT_PATH
    unset UNZIP UNZIPOPT ZIPINFO ZIPINFOOPT
    [[ $EUID == 0 && $0 == /usr/local/sbin/ape-deploy-lite-lab13-remote ]] || lite_die 'unsafe lab executor invocation'
    lab_settings || lite_die 'unsafe lab identity'
    for parent in /usr /usr/local /usr/local/sbin /opt /etc /etc/ape-lite-lab13 /run; do
        lite_directory "$parent" 0022 || lite_die 'unsafe lab parent directory'
    done
    lite_file "$0" 0022 && lite_file "$LITE_LOCK" 0077 && lab_run_safe || lite_die 'unsafe lab installation'
    lite_run "$@"
fi
SETTINGS
sed -e 's/ape-vps/ape-lite-lab13/g' -e 's/ape-deploy-lite-remote\.sh/ape-deploy-lite-lab13-remote/g' \
    -e 's|/usr/local/sbin/ape-deploy-lite-remote|/usr/local/sbin/ape-deploy-lite-lab13-remote|g' \
    -e 's/ape-deploy-lite\.sh/ape-deploy-lite-lab13.sh/g' \
    "$here/../ape-deploy-lite.sh" > "$out/ape-deploy-lite-lab13.sh"
for file in ape-lite-lab13-start-guard assert-http ape-deploy-lite-lab13.service guard.conf tmpfiles.conf sudoers.conf README.md REPORT-1.3.6.md; do
    cp -- "$here/$file" "$out/$file"
done
sed "/^# SQL_MANIFEST_FUNCTIONS$/r $here/sql-manifest.sh" "$here/ape-lite-lab13-db" > "$out/ape-lite-lab13-db"
[[ $(grep -c '^sql_manifest() {' "$out/ape-lite-lab13-db") == 1 ]]
[[ $(grep -c '^ *lab_release_access ' "$out/ape-deploy-lite-lab13-remote") == 2 ]]
for exe in ape-deploy-lite-lab13-remote ape-deploy-lite-lab13.sh ape-lite-lab13-start-guard ape-lite-lab13-db assert-http; do
    chmod 0755 "$out/$exe"
    bash -n "$out/$exe"
done
for point in after-pending after-stop after-switch after-candidate-health; do
    [[ $(grep -c "lab_checkpoint $point" "$out/ape-deploy-lite-lab13-remote") == 1 ]]
done
(cd -- "$out" && sha256sum -- * > SHA256SUMS)
