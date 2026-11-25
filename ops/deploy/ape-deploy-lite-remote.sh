#!/bin/bash
# The installed copy is root-owned and has no environment-configurable paths.
# A failure anywhere in a guard chain must reject the operation.
# shellcheck disable=SC2015

lite_error() { printf 'APE Lite: %s\n' "$*" >&2; }
lite_die() { lite_error "$*"; exit 1; }
lite_uncertain() { lite_error "$*; inspect status before recover"; exit 4; }
lite_version_format() { [[ $1 =~ ^[0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9}$ ]]; }
lite_sha_format() { [[ $1 =~ ^[a-f0-9]{64}$ ]]; }
lite_size_format() { [[ $1 =~ ^[1-9][0-9]{0,8}$ ]] && (( $1 <= 268435456 )); }
lite_boot_format() { [[ $1 =~ ^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$ ]]; }

lite_sha() {
    local line
    line=$(sha256sum < "$1") || return 1
    printf '%s\n' "${line%% *}"
}

lite_jar_version() {
    local file=$1
    timeout 20 unzip -Z1 "$file" | awk '
        tolower($0) == "meta-inf/manifest.mf" { manifests++; if ($0 == "META-INF/MANIFEST.MF") exact++ }
        $0 == "BOOT-INF/classes/templates/papers/v2/index.html" { papers++ }
        $0 == "BOOT-INF/classes/static/css/papers-v2.css" { css++ }
        /^BOOT-INF\/lib\/(flyway|liquibase)[^/]*\.jar$/ ||
        /^BOOT-INF\/classes\/db\/(migration|changelog)\// ||
        /^BOOT-INF\/classes\/(schema|data)(-[^/]*)?\.sql$/ { migration = 1 }
        END { if (manifests != 1 || exact != 1 || papers != 1 || css != 1 || migration) exit 1 }' || return 1

    timeout 20 unzip -p "$file" META-INF/MANIFEST.MF | awk '
        function save() {
            if (key == "implementation-version") {
                if (!main || ++versions != 1) invalid = 1
                version = value
            }
        }
        {
            bytes += length($0) + 1
            if (bytes > 131072) { invalid = 1; exit }
            sub(/\r$/, "")
            if ($0 == "") { save(); key = ""; main = 0; next }
            if (NR == 1) {
                main = 1
                if (tolower($0) !~ /^manifest-version: /) invalid = 1
            }
            if ($0 ~ /^ /) {
                if (key == "") invalid = 1
                value = value substr($0, 2)
                next
            }
            save()
            if ($0 !~ /^[A-Za-z0-9][A-Za-z0-9_-]*: /) { invalid = 1; next }
            separator = index($0, ": ")
            key = tolower(substr($0, 1, separator - 1))
            value = substr($0, separator + 2)
        }
        END {
            save()
            if (invalid || versions != 1 || version !~ /^[0-9]+\.[0-9]+\.[0-9]+$/) exit 1
            print version
        }'
}

lite_permissions() {
    local info owner mode
    [[ ! -L $1 ]] || return 1
    info=$(stat -c '%u %a' -- "$1") || return 1
    read -r owner mode <<< "$info"
    [[ $owner == "$LITE_OWNER" && $mode =~ ^[0-7]{3,4}$ ]] && (( (8#$mode & $2) == 0 ))
}

lite_directory() {
    [[ -d $1 ]] && lite_permissions "$1" "$2"
}

lite_file() {
    [[ -f $1 ]] && lite_permissions "$1" "$2"
}

lite_release() { printf '%s/ape-%s.jar\n' "$LITE_RELEASES" "$1"; }

lite_pointer() {
    local target
    [[ -L $LITE_LINK ]] || return 1
    target=$(readlink -- "$LITE_LINK") || return 1
    case $target in
        releases/ape-*.jar) target="$LITE_ROOT/$target" ;;
        "$LITE_RELEASES"/ape-*.jar) ;;
        *) return 1 ;;
    esac
    local name=${target##*/} version
    version=${name#ape-}
    version=${version%.jar}
    lite_version_format "$version" && [[ $target == "$(lite_release "$version")" ]] || return 1
    printf '%s\n' "$version"
}

lite_verify_release() {
    local path
    path=$(lite_release "$1")
    lite_file "$path" 0022 && [[ $(lite_sha "$path") == "$2" && $(lite_jar_version "$path") == "$1" ]]
}

lite_authorized() {
    local pair="$old_version $old_sha $new_version $new_sha" row evidence digest
    lite_file "$LITE_APPROVALS" 0077 || return 1
    row=$(awk -v pair="$pair" 'index($0, pair " ") == 1 { row = $0; matches++ }
        END { if (matches != 1) exit 1; print row }' "$LITE_APPROVALS") || return 1
    evidence=${row##* }
    lite_sha_format "$evidence" &&
        [[ $row == "$pair no-schema-change rollback-compatible runtime-no-ddl $evidence" ]] || return 1
    digest=$(printf '%s\n' "$row" | sha256sum) || return 1
    digest=${digest%% *}
    [[ -z $approval_revision || $digest == "$approval_revision" ]] || return 1
    approval_revision=$digest
}

lite_approval_locked() {
    local result=0
    lite_file "$LITE_APPROVAL_LOCK" 0077 && exec 8<"$LITE_APPROVAL_LOCK" || return 4
    if flock -w 5 -x 8 && lite_authorized; then
        "$@" || result=$?
    else
        result=4
    fi
    exec 8<&-
    return "$result"
}

lite_read_state() {
    approval_revision='' operation_boot=''
    lite_file "$LITE_RECORD" 0077 && [[ $(stat -c %s -- "$LITE_RECORD") -le 384 ]] || return 1
    local -a lines
    mapfile -t lines < "$LITE_RECORD" || return 1
    [[ ${#lines[@]} == 1 && $(stat -c %s -- "$LITE_RECORD") == "$((${#lines[0]} + 1))" ]] || return 1
    if [[ ${lines[0]} == idle ]]; then
        state=idle
        return 0
    fi
    local extra
    IFS=' ' read -r state old_version old_sha new_version new_sha approval_revision operation_boot extra <<< "${lines[0]}"
    [[ -z $extra && $old_version != "$new_version" && $old_sha != "$new_sha" &&
        ${lines[0]} == "$state $old_version $old_sha $new_version $new_sha $approval_revision $operation_boot" ]] &&
        lite_version_format "$old_version" && lite_sha_format "$old_sha" &&
        lite_version_format "$new_version" && lite_sha_format "$new_sha" &&
        lite_sha_format "$approval_revision" && lite_boot_format "$operation_boot" || return 1
    case $state in pending|committed|rolled-back) ;; *) return 1 ;; esac
}

lite_save_state() {
    record_tmp=$(mktemp "$LITE_STATE/.operation.XXXXXXXX") || return 1
    printf '%s %s %s %s %s %s %s\n' "$1" "$old_version" "$old_sha" "$new_version" "$new_sha" \
        "$approval_revision" "$operation_boot" > "$record_tmp" &&
        sync -- "$record_tmp" && mv -Tf -- "$record_tmp" "$LITE_RECORD" &&
        sync -- "$LITE_STATE" || return 1
    record_tmp=
    state=$1
}

lite_switch() {
    local version=$1 current
    current=$(lite_pointer) || return 1
    [[ $current == "$old_version" || $current == "$new_version" ]] || return 1
    switch_tmp=$(mktemp -d "$LITE_ROOT/.lite-switch.XXXXXXXX") || return 1
    ln -s -- "$(lite_release "$version")" "$switch_tmp/ape.jar" &&
        mv -Tf -- "$switch_tmp/ape.jar" "$LITE_LINK" &&
        sync -- "$switch_tmp" "$LITE_ROOT" || return 1
    rmdir -- "$switch_tmp" || return 1
    switch_tmp=
}

lite_systemctl() { timeout -k 2 120 systemctl "$@"; }
lite_query() { timeout -k 1 5 systemctl "$@"; }

lite_unit() {
    local fields key value load='' user='' directory='' cgroup=''
    active_state='' sub_state='' main_pid='' unit_cgroup=''
    fields=$(lite_query show "$LITE_UNIT" --no-pager -p LoadState -p ActiveState -p SubState \
        -p MainPID -p User -p WorkingDirectory -p ControlGroup) || return 1
    while IFS='=' read -r key value; do
        case $key in
            LoadState) load=$value ;;
            ActiveState) active_state=$value ;;
            SubState) sub_state=$value ;;
            MainPID) main_pid=$value ;;
            User) user=$value ;;
            WorkingDirectory) directory=$value ;;
            ControlGroup) cgroup=$value ;;
        esac
    done <<< "$fields"
    unit_cgroup=$cgroup
    [[ $load == loaded && $user == "$LITE_SERVICE_USER" && $directory == "$LITE_ROOT" &&
        -n $active_state && -n $sub_state && $main_pid =~ ^[0-9]+$ &&
        ( -z $cgroup || $cgroup == "$LITE_GROUP" ) ]]
}

lite_no_jobs() {
    local jobs
    jobs=$(lite_query list-jobs --no-legend --no-pager --plain --full) || return 1
    awk -v unit="$LITE_UNIT" '$2 == unit { busy = 1 } END { exit busy }' <<< "$jobs"
}

lite_cgroup_empty() {
    local path="$LITE_CGROUP_ROOT$LITE_GROUP" members
    [[ -f $LITE_CGROUP_ROOT/cgroup.procs ]] || return 1
    [[ -e $path ]] || return 0
    members=$(find "$path" -name cgroup.procs -exec cat {} +) && [[ -z $members ]]
}

lite_listeners() { timeout 5 ss -H -ltnp "sport = :$LITE_PORT"; }

lite_down() {
    local listeners
    lite_unit && [[ $main_pid == 0 && ( $active_state == inactive || $active_state == failed ) ]] &&
        lite_no_jobs && lite_cgroup_empty &&
        listeners=$(lite_listeners) && [[ -z $listeners ]]
}

lite_listener_matches() {
    local listeners
    listeners=$(lite_listeners) || return 1
    awk -v pid="$1" -v port="$LITE_PORT" '
        $1 == "LISTEN" && ($4 == "127.0.0.1:" port || $4 == "[::ffff:127.0.0.1]:" port) {
            while (match($0, /pid=[0-9]+/)) {
                if (substr($0, RSTART + 4, RLENGTH - 4) != pid) other = 1
                seen++
                $0 = substr($0, RSTART + RLENGTH)
            }
        }
        END { exit !(NR == 1 && seen >= 1 && !other) }' <<< "$listeners"
}

lite_http() {
    local path=$1 status=$2 accept=${3:-'*/*'}
    curl -q --silent --noproxy '*' --connect-timeout 1 --max-time 2 \
        -H "Accept: $accept" \
        --output /dev/null --dump-header - --write-out '\nAPE_HTTP_STATUS %{http_code}\n' \
        "http://127.0.0.1:$LITE_PORT$path" | awk -v expected="$status" -v port="$LITE_PORT" '
        { sub(/\r$/, "") }
        /^HTTP\// { locations = 0; location = "" }
        tolower($0) ~ /^location:/ {
            locations++
            location = substr($0, index($0, ":") + 1)
            sub(/^[ \t]+/, "", location)
            sub(/[ \t]+$/, "", location)
        }
        /^APE_HTTP_STATUS / { code = $2 }
        END {
            if (expected == 200) exit !(code == 200)
            exit !(code == 401 || (code == 302 && locations == 1 &&
                    (location == "/login" || location == "http://127.0.0.1:" port "/login")))
        }'
}

lite_java_identity() {
    local pid=$1 proc="$LITE_PROC_ROOT/$1" executable line index
    local -a arguments fields
    awk -v uid="$LITE_SERVICE_UID" '$1 == "Uid:" { ok = (NF == 5 && $2 == uid && $3 == uid && $4 == uid && $5 == uid) }
        END { exit !ok }' "$proc/status" || return 1
    awk -F: -v group="$LITE_GROUP" -v unified="$LITE_CGROUP_UNIFIED" '
        (unified && $1 == "0" && $2 == "") || (!unified && $2 == "name=systemd") { count++; path = $3 }
        END { exit !(count == 1 && path == group) }' "$proc/cgroup" || return 1
    executable=$(readlink -f -- "$proc/exe") && [[ ${executable##*/} == java ]] || return 1
    mapfile -d '' -t arguments < "$proc/cmdline" || return 1
    for ((index = 1; index + 1 < ${#arguments[@]}; index++)); do
        [[ ${arguments[index]} == -jar ]] || continue
        case ${arguments[index + 1]} in
            "$LITE_LINK") ;;
            ape.jar|./ape.jar) [[ $(readlink -f -- "$proc/cwd") == "$LITE_ROOT" ]] || return 1 ;;
            *) return 1 ;;
        esac
        line=$(< "$proc/stat") || return 1
        # The command name in stat can contain spaces or parentheses.
        read -r -a fields <<< "${line##*) }"
        [[ ${fields[19]:-} =~ ^[0-9]+$ ]] || return 1
        printf '%s:%s\n' "$pid" "${fields[19]}"
        return 0
    done
    return 1
}

lite_process() {
    lite_unit && [[ $active_state == active && $sub_state == running && $main_pid != 0 &&
        $unit_cgroup == "$LITE_GROUP" ]] &&
        lite_no_jobs && lite_listener_matches "$main_pid" && lite_java_identity "$main_pid"
}

lite_wait_healthy() {
    local deadline=$((SECONDS + LITE_HEALTH_SECONDS)) pid previous=
    healthy_identity=
    while (( SECONDS < deadline )); do
        if pid=$(lite_process) && lite_http /papers 200 && lite_http /api/papers 200 &&
            lite_http /api/paperLogs denied '*/*' && lite_http /api/paperLogs denied application/json &&
            [[ $(lite_process) == "$pid" ]] && (( SECONDS < deadline )); then
            if [[ $pid == "$previous" ]]; then
                healthy_identity=$pid
                return 0
            fi
            previous=$pid
        else
            previous=
        fi
        sleep "$LITE_POLL"
    done
    return 1
}

lite_stop() {
    [[ -r $LITE_CGROUP_ROOT/cgroup.procs ]] && lite_unit && lite_no_jobs || return 1
    lite_systemctl stop "$LITE_UNIT" --job-mode=fail >/dev/null || return 1
    lite_down
}

lite_start() {
    local version=$1 rc=0 current
    lite_down && lite_verify_release "$version" "$2" || return 4
    current=$(lite_pointer) || return 4
    if [[ $current != "$version" ]]; then
        lite_switch "$version" || return 4
    fi
    lite_authorized || return 4
    lite_systemctl start "$LITE_UNIT" --job-mode=fail >/dev/null || rc=$?
    # Killing the systemctl client does not cancel a submitted systemd job.
    if (( rc == 124 || rc >= 128 )); then return 4; fi
    lite_no_jobs || return 4
    (( rc == 0 ))
}

lite_record_health() {
    [[ $(lite_process) == "$healthy_identity" ]] || return 1
    lite_save_state "$1" || return 4
    if [[ $(lite_process) != "$healthy_identity" ]]; then
        lite_save_state pending || return 4
        return 1
    fi
}

lite_finish() {
    [[ $(lite_pointer) == "$2" ]] && lite_verify_release "$2" "$3" || return 4
    lite_wait_healthy || return 1
    lite_approval_locked lite_record_health "$1"
}

lite_recover() {
    local current rc=0
    lite_approval_locked lite_verify_release "$old_version" "$old_sha" ||
        lite_uncertain 'approval or previous release could not be verified'
    current=$(lite_pointer) || lite_uncertain 'active link cannot be identified'
    [[ $current == "$old_version" || $current == "$new_version" ]] || lite_uncertain 'active link is outside this operation'
    if [[ $current == "$old_version" ]]; then
        lite_finish rolled-back "$old_version" "$old_sha" || rc=$?
        (( rc != 4 )) || lite_uncertain 'cannot confirm the rollback'
    fi
    if [[ $current != "$old_version" ]] || (( rc != 0 )); then
        lite_stop || lite_uncertain 'cannot confirm that the service stopped'
        lite_approval_locked lite_start "$old_version" "$old_sha" && lite_finish rolled-back "$old_version" "$old_sha" ||
            lite_uncertain 'previous service could not be started and verified'
    fi
    printf 'APE Lite: rollback verified, active=%s\n' "$old_version"
}

lite_space() {
    local bytes=$1 path=$2 free inodes
    free=$(df -B1 --output=avail -- "$path" | awk 'NR == 2 {print $1}') || return 1
    inodes=$(df --output=iavail -- "$path" | awk 'NR == 2 {print $1}') || return 1
    [[ $free =~ ^[0-9]{1,18}$ && $inodes =~ ^[0-9]{1,18}$ ]] &&
        (( 10#$free >= bytes + 16777216 && 10#$inodes >= 16 ))
}

lite_deploy() {
    local size=$3 destination rc=0
    [[ $state != pending ]] || lite_uncertain 'an operation is already pending'
    [[ -r $LITE_CGROUP_ROOT/cgroup.procs ]] || lite_die 'unsupported systemd cgroup layout'
    new_version=$1 new_sha=$2
    old_version=$(lite_pointer) || lite_die 'invalid active link'
    [[ $old_version != "$new_version" ]] || lite_die 'candidate is already active'
    lite_file "$(lite_release "$old_version")" 0022 || lite_die 'unsafe active JAR'
    old_sha=$(lite_sha "$(lite_release "$old_version")") || lite_die 'cannot hash active release'
    lite_authorized && lite_verify_release "$old_version" "$old_sha" || lite_die 'active release or release pair is not approved'
    destination=$(lite_release "$new_version")
    [[ ! -e $destination && ! -L $destination ]] || lite_die 'versioned release already exists'
    lite_space "$size" "$LITE_RELEASES" && lite_space 0 "$LITE_ROOT" && lite_space 0 "$LITE_STATE" ||
        lite_die 'insufficient free space or inodes'

    staged=$(mktemp "$LITE_RELEASES/.lite-jar.XXXXXXXX") || lite_die 'cannot allocate staging file'
    timeout -k 2 300 head -c "$((size + 1))" > "$staged" || lite_die 'JAR transfer failed'
    [[ $(stat -c %s -- "$staged") == "$size" && $(lite_sha "$staged") == "$new_sha" ]] ||
        lite_die 'staged size or SHA-256 does not match'
    [[ $(lite_jar_version "$staged") == "$new_version" ]] || lite_die 'staged JAR version or structure does not match'
    timeout 30 unzip -tqq "$staged" >/dev/null || lite_die 'invalid JAR archive'
    chmod 0444 -- "$staged" && sync -- "$staged" || lite_die 'cannot protect staged JAR'
    lite_wait_healthy || lite_die 'baseline service did not pass health checks'
    [[ $(lite_pointer) == "$old_version" ]] && lite_verify_release "$old_version" "$old_sha" &&
        lite_authorized || lite_die 'active release or approval changed'
    operation_boot=$LITE_BOOT_ID
    lite_approval_locked lite_save_state pending || lite_uncertain 'cannot persist operation intent with current approval'

    ln -T -- "$staged" "$destination" && sync -- "$LITE_RELEASES" ||
        lite_uncertain 'cannot publish the new version without replacing a file'
    rm -f -- "$staged" || lite_uncertain 'cannot unlink staging file'
    staged=
    lite_stop || lite_uncertain 'cannot confirm that the service stopped'
    lite_approval_locked lite_start "$new_version" "$new_sha" || rc=$?
    (( rc != 4 )) || lite_uncertain 'candidate start or approval is unresolved'
    if (( rc == 0 )); then
        lite_finish committed "$new_version" "$new_sha" || rc=$?
    fi
    (( rc != 4 )) || lite_uncertain 'cannot confirm the candidate or its approval'
    if (( rc == 0 )); then
        printf 'APE Lite: deployment verified, active=%s sha256=%s\n' "$new_version" "$new_sha"
    else
        lite_error 'candidate did not pass verification'
        lite_recover
        return 3
    fi
}

lite_cleanup() {
    [[ -z $staged ]] || rm -f -- "$staged"
    [[ -z $record_tmp ]] || rm -f -- "$record_tmp"
    if [[ -n $switch_tmp ]]; then
        rm -f -- "$switch_tmp/ape.jar"
        rmdir -- "$switch_tmp"
    fi
}

lite_run() {
    local action=${1:-} executable current expected_version='' expected_sha='' lock_mode=-x
    staged='' record_tmp='' switch_tmp=''
    case $action in
        deploy)
            [[ $# == 4 ]] && lite_version_format "$2" && lite_sha_format "$3" && lite_size_format "$4" ||
                lite_die 'usage: deploy VERSION SHA256 BYTE_COUNT'
            ;;
        status|recover) [[ $# == 1 ]] || lite_die 'unexpected arguments' ;;
        *) lite_die 'expected deploy, status or recover' ;;
    esac
    for executable in awk cat chmod curl df find flock head ln mktemp mv readlink rm rmdir sha256sum ss stat sync systemctl timeout unzip; do
        command -v "$executable" >/dev/null || lite_die "missing tool: $executable"
    done
    lite_directory "$LITE_ROOT" 0022 && lite_directory "$LITE_RELEASES" 0022 &&
        lite_directory "$LITE_STATE" 0077 || lite_die 'unsafe directory layout'
    lite_file "$LITE_LOCK" 0077 || lite_die 'operation lock missing or unsafe'
    exec 9<"$LITE_LOCK" || lite_die 'cannot open lock'
    [[ $action != status ]] || lock_mode=-s
    flock "$lock_mode" -n 9 || { lite_error 'busy; retry status after the running operation'; return 75; }
    trap lite_cleanup EXIT
    trap 'lite_uncertain "execution interrupted"' HUP INT TERM
    lite_read_state || lite_uncertain 'operation record missing or invalid'
    case $state in
        committed) expected_version=$new_version; expected_sha=$new_sha ;;
        rolled-back) expected_version=$old_version; expected_sha=$old_sha ;;
    esac
    if [[ $action == status ]]; then
        current=$(lite_pointer) || lite_uncertain 'active link cannot be identified'
        lite_unit || lite_uncertain 'cannot inspect expected systemd service'
        local jobs=unconfirmed
        if lite_no_jobs; then jobs=none; fi
        printf 'APE Lite: state=%s active-link=%s service=%s main-pid=%s jobs=%s\n' \
            "$state" "$current" "$active_state" "$main_pid" "$jobs"
        if [[ $state != idle ]]; then
            printf 'previous=%s sha256=%s candidate=%s sha256=%s\n' "$old_version" "$old_sha" "$new_version" "$new_sha"
            printf 'approval=%s operation-boot=%s current-boot=%s\n' "$approval_revision" "$operation_boot" "$LITE_BOOT_ID"
        fi
        [[ $jobs == none ]] || lite_uncertain 'a systemd job is pending or could not be inspected'
        if [[ $state == pending ]]; then
            [[ $current == "$old_version" || $current == "$new_version" ]] ||
                lite_uncertain 'active link is outside this operation'
            lite_uncertain 'operation pending'
        fi
        if [[ -n $expected_version ]]; then
            [[ $current == "$expected_version" ]] && lite_verify_release "$current" "$expected_sha" ||
                lite_uncertain 'active release disagrees with the last verified operation'
        fi
        lite_process >/dev/null && lite_wait_healthy || lite_uncertain 'active service is not healthy'
        return 0
    fi
    if [[ -n $expected_version ]]; then
        [[ $(lite_pointer) == "$expected_version" ]] && lite_verify_release "$expected_version" "$expected_sha" ||
            lite_uncertain 'active release disagrees with the last verified operation'
    fi
    if [[ $action == recover ]]; then
        [[ $state != idle ]] || lite_die 'no recorded operation'
        if [[ $state != pending ]]; then
            lite_no_jobs || lite_uncertain 'a systemd job is pending or could not be inspected'
            if lite_process >/dev/null && lite_wait_healthy; then
                printf 'APE Lite: %s release remains healthy, active=%s\n' "$state" "$expected_version"
                return 0
            fi
            lite_approval_locked lite_save_state pending || lite_uncertain 'cannot reopen operation with current approval'
        fi
        lite_recover
        return
    fi
    [[ $state != pending ]] || lite_uncertain 'an operation is already pending'
    approval_revision=
    lite_deploy "$2" "$3" "$4"
}

lite_remote_main() {
    set -euo pipefail
    umask 077
    export PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C
    unset DBUS_SYSTEM_BUS_ADDRESS SYSTEMD_BUS_ADDRESS SYSTEMD_HOST SYSTEMD_MACHINE SYSTEMD_UNIT_PATH
    unset UNZIP UNZIPOPT ZIPINFO ZIPINFOOPT
    [[ $EUID == 0 ]] || lite_die 'installed executor must be invoked as root'
    LITE_ROOT=/opt/ape
    LITE_RELEASES=/opt/ape/releases
    LITE_LINK=/opt/ape/ape.jar
    LITE_STATE=/opt/ape/.deploy-lite
    LITE_RECORD=$LITE_STATE/operation
    LITE_LOCK=$LITE_STATE/lock
    LITE_APPROVALS=/etc/ape/deploy-lite.allowlist
    LITE_APPROVAL_LOCK=/etc/ape/deploy-lite.allowlist.lock
    LITE_OWNER=0
    [[ $0 == /usr/local/sbin/ape-deploy-lite-remote ]] && lite_file "$0" 0022 &&
        lite_directory /usr 0022 && lite_directory /usr/local 0022 && lite_directory /usr/local/sbin 0022 ||
        lite_die 'unsafe installed executor or path'
    lite_directory /opt 0022 && lite_directory /etc 0022 && lite_directory /etc/ape 0022 || lite_die 'unsafe parent directory'
    LITE_SERVICE_USER=ape-svc
    LITE_SERVICE_UID=$(id -u "$LITE_SERVICE_USER") && [[ $LITE_SERVICE_UID =~ ^[1-9][0-9]*$ ]] ||
        lite_die 'cannot resolve service UID'
    LITE_UNIT=ape.service
    LITE_PORT=8088
    LITE_GROUP=/system.slice/ape.service
    LITE_PROC_ROOT=/proc
    LITE_BOOT_ID=$(< /proc/sys/kernel/random/boot_id)
    lite_boot_format "$LITE_BOOT_ID" || lite_die 'cannot identify current boot'
    LITE_CGROUP_ROOT=/sys/fs/cgroup/systemd
    LITE_CGROUP_UNIFIED=0
    if [[ -f /sys/fs/cgroup/cgroup.controllers ]]; then
        LITE_CGROUP_ROOT=/sys/fs/cgroup
        LITE_CGROUP_UNIFIED=1
    fi
    LITE_HEALTH_SECONDS=45
    LITE_POLL=1
    lite_run "$@"
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
    lite_remote_main "$@"
fi
