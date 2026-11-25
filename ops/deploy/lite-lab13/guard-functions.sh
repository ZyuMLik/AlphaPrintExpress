# Loaded only by the generated laboratory executor.
# shellcheck shell=bash
# shellcheck disable=SC2016,SC2154
lab_run_safe() {
    [[ ! -L $LAB_RUN && -d $LAB_RUN && $(stat -c '%u:%g:%a' -- "$LAB_RUN") == "$LITE_OWNER:$LAB_GROUP:700" ]]
}

lab_pair_evidence() {
    local evidence=$1 group header version_a hash_a version_b hash_b manifest_a manifest_b extra
    local record="$LAB_CONF/pair-evidence/$1.txt"
    lite_directory "$LAB_CONF/pair-evidence" 0077 && lite_file "$record" 0077 &&
        [[ $(lite_sha "$record") == "$evidence" ]] || return 1
    IFS=' ' read -r header version_a hash_a version_b hash_b manifest_a manifest_b extra < "$record" || return 1
    [[ $header == sql-manifests-v1 && $version_a == "$old_version" && $hash_a == "$old_sha" &&
       $version_b == "$new_version" && $hash_b == "$new_sha" && -z $extra ]] &&
        lite_sha_format "$manifest_a" && lite_sha_format "$manifest_b" || return 1
    group=$(sql_audit_gid) && [[ $group =~ ^[1-9][0-9]*$ ]] || return 1
    sql_manifest "$LAB_CONF" A "$LITE_OWNER" "$group" verify "$manifest_a" &&
        sql_manifest "$LAB_CONF" B "$LITE_OWNER" "$group" verify "$manifest_b"
}

lab_controller_start() {
    local line
    local -a fields
    line=$(< "$LITE_PROC_ROOT/$1/stat") || return 1
    read -r -a fields <<< "${line##*) }"
    [[ ${fields[0]:-} != Z && ${fields[19]:-} =~ ^[0-9]+$ ]] || return 1
    printf '%s\n' "${fields[19]}"
}

lab_exclusive_fd() {
    local pid=$1 fd=$2 path=$3 target="$LITE_PROC_ROOT/$1/fd/$2"
    lite_file "$path" 0077 &&
        [[ $(stat -Lc '%d:%i' -- "$target") == "$(stat -c '%d:%i' -- "$path")" ]] &&
        awk '$1 == "lock:" && $3 == "FLOCK" && $4 == "ADVISORY" && $5 == "WRITE" && $8 == 0 && $9 == "EOF" { found=1 }
            END { exit !found }' "$LITE_PROC_ROOT/$pid/fdinfo/$fd"
}

lab_controller_owns_locks() {
    local pid=$1 ticks=$2
    [[ $pid =~ ^[1-9][0-9]*$ && $ticks =~ ^[0-9]+$ && $(lab_controller_start "$pid") == "$ticks" ]] &&
        awk -v uid="$LITE_OWNER" '$1 == "Uid:" { valid=($2 == uid && $3 == uid && $4 == uid && $5 == uid) }
            END { exit !valid }' "$LITE_PROC_ROOT/$pid/status" &&
        lab_exclusive_fd "$pid" 9 "$LITE_LOCK" && lab_exclusive_fd "$pid" 8 "$LITE_APPROVAL_LOCK" &&
        [[ $(lab_controller_start "$pid") == "$ticks" ]]
}

lab_uptime() {
    local uptime rest
    read -r uptime rest < "$LITE_PROC_ROOT/uptime" && [[ $uptime =~ ^[0-9]+\.[0-9]+$ ]] || return 1
    printf '%s\n' "${uptime%%.*}"
}

lab_target_hash() {
    if [[ $1 == "$old_version" ]]; then
        printf '%s\n' "$old_sha"
    elif [[ $1 == "$new_version" ]]; then
        printf '%s\n' "$new_sha"
    else
        return 1
    fi
}

lab_release_access() {
    local jar
    for jar in "$LITE_ROOT" "$LITE_RELEASES"; do
        [[ ! -L $jar && -d $jar && $(stat -c '%u:%g:%a' -- "$jar") == "$LITE_OWNER:$LAB_GROUP:755" ]] || return 1
    done
    for jar in "$@"; do
        [[ ! -L $jar && -f $jar && $(stat -c '%u:%g:%a' -- "$jar") == "$LITE_OWNER:$LAB_GROUP:444" ]] || return 1
    done
    timeout -k 1 5 runuser -u "$LITE_SERVICE_USER" -- /bin/bash -c '
        [[ -r $1 && -x $1 && -r $2 && -x $2 ]] || exit 1
        shift 2
        for jar; do
            [[ -r $jar ]] && /usr/bin/head -c 1 -- "$jar" >/dev/null || exit 1
        done' lite-access "$LITE_ROOT" "$LITE_RELEASES" "$@"
}

lab_release_health() {
    local expected=${1:-} accept=${2:-application/json} body code result=1
    [[ -n $expected ]] || expected=$(lite_pointer) || return 1
    body=$(mktemp) || return 1
    if code=$(curl -q --silent --noproxy '*' --connect-timeout 1 --max-time 2 --max-filesize 4194304 \
        -H "Accept: $accept" -o "$body" -w '%{http_code}' "http://127.0.0.1:$LITE_PORT/api/papers") &&
        [[ $code == 200 ]] && python3 -c 'import json, sys
def unique(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("duplicate JSON field")
    return result
with open(sys.argv[1], "rb") as body, open(sys.argv[2]) as identity:
    payload = body.read(4194305)
    if len(payload) > 4194304:
        sys.exit(1)
    response = json.loads(payload.decode("utf-8"), object_pairs_hook=unique)
    _, uuid, port, schema, account, marker = identity.read().rstrip("\n").split("\t")
    db = response.get("labDatabase")
    sys.exit(not (response.get("labRelease") == sys.argv[3] and db == {
        "serverUuid": uuid, "port": int(port), "schema": schema, "currentUser": account, "marker": marker
    }))' "$body" "$LAB_DB_IDENTITY" "$expected" 2>/dev/null; then
        result=0
    fi
    rm -f -- "$body" || return 1
    return "$result"
}

lab_issue_permit() {
    local pid=$BASHPID ticks now version hash record_hash temporary prior
    lab_run_safe && [[ $state == pending ]] || return 1
    ticks=$(lab_controller_start "$pid") && lab_controller_owns_locks "$pid" "$ticks" || return 1
    now=$(lab_uptime) && version=$(lite_pointer) && hash=$(lab_target_hash "$version") &&
        record_hash=$(lite_sha "$LITE_RECORD") || return 1
    # A previous controller cannot still own either lock at this point.
    for prior in "$LAB_PERMIT" "$LAB_RECEIPT"; do
        if [[ -e $prior || -L $prior ]]; then
            lite_file "$prior" 0077 && rm -- "$prior" || return 1
        fi
    done
    temporary=$(mktemp "$LAB_RUN/.permit.XXXXXXXX") || return 1
    if ! printf '%s %s %s %s %s %s %s %s\n' "$LITE_BOOT_ID" "$pid" "$ticks" "$((now + 75))" \
        "$record_hash" "$approval_revision" "$version" "$hash" > "$temporary" ||
        ! ln -T -- "$temporary" "$LAB_PERMIT"; then
        rm -f -- "$temporary"
        return 1
    fi
    rm -- "$temporary"
}

lab_guard_pending() {
    local phase=${1:-prepare} token=$LAB_PERMIT boot pid ticks expires record_hash revision version hash extra now
    [[ $phase != verify ]] || token=$LAB_RECEIPT
    lab_run_safe && lite_file "$token" 0077 &&
        [[ $(stat -c '%a' -- "$token") == 600 && $(stat -c '%s' -- "$token") -le 400 ]] &&
        IFS=' ' read -r boot pid ticks expires record_hash revision version hash extra < "$token" || return 1
    now=$(lab_uptime) || return 1
    [[ -z $extra && $boot == "$LITE_BOOT_ID" && $expires =~ ^[1-9][0-9]{0,11}$ ]] &&
        (( now <= expires && expires <= now + 75 )) &&
        lab_controller_owns_locks "$pid" "$ticks" &&
        [[ $revision == "$approval_revision" && $record_hash == "$(lite_sha "$LITE_RECORD")" &&
           $version == "$(lite_pointer)" && $hash == "$(lab_target_hash "$version")" ]] &&
        lite_authorized && lite_verify_release "$version" "$hash" &&
        lab_controller_owns_locks "$pid" "$ticks" || return 1
    if [[ $phase == prepare ]]; then
        [[ ! -e $LAB_RECEIPT && ! -L $LAB_RECEIPT ]] && mv -T -- "$token" "$LAB_RECEIPT" || return 1
    else
        rm -- "$token" || return 1
    fi
    lab_controller_owns_locks "$pid" "$ticks"
}

lab_guard_stable() (
    local release digest extra
    lite_file "$LITE_LOCK" 0077 && lite_file "$LITE_APPROVAL_LOCK" 0077 || return 1
    exec 9<"$LITE_LOCK" 8<"$LITE_APPROVAL_LOCK"
    flock -s -n 9 && flock -s -n 8 && lite_read_state || return 1
    case $state in
        idle)
            lite_file "$LAB_BASELINE" 0077 &&
                IFS=' ' read -r release digest extra < "$LAB_BASELINE" &&
                [[ -z $extra ]] && lite_version_format "$release" && lite_sha_format "$digest" || return 1
            ;;
        committed) lite_authorized || return 1; release=$new_version; digest=$new_sha ;;
        rolled-back) lite_authorized || return 1; release=$old_version; digest=$old_sha ;;
        *) return 1 ;;
    esac
    [[ $(lite_pointer) == "$release" ]] && lite_verify_release "$release" "$digest"
)

lab_guard() {
    lab_run_safe && lite_read_state || return 1
    if [[ $state == pending ]]; then
        lab_guard_pending "$@"
    else
        lab_guard_stable
    fi
}

lab_checkpoint() {
    local armed
    lab_run_safe && lite_file "$LAB_RUN/arm" 0077 || return 0
    IFS= read -r armed < "$LAB_RUN/arm" || return 1
    [[ $armed == "$1" ]] || return 0
    rm -- "$LAB_RUN/arm" || return 1
    printf '%s %s\n' "$1" "$BASHPID" > "$LAB_RUN/paused" || return 1
    while [[ -e $LAB_RUN/paused ]]; do
        sleep .2 8<&- 9>&-
    done
}

lite_systemctl() {
    local rc=0
    if [[ $1 == start ]]; then
        lab_checkpoint after-switch && lab_issue_permit || return 125
        timeout -k 2 120 systemctl "$@" 8<&- 9>&- || rc=$?
        rm -f -- "$LAB_PERMIT" "$LAB_RECEIPT" || return 125
        return "$rc"
    fi
    timeout -k 2 120 systemctl "$@" 8<&- 9>&-
}
