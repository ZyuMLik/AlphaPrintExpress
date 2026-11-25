#!/bin/bash
set -euo pipefail
export LC_ALL=C
umask 077

here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=ops/deploy/ape-deploy-lite-remote.sh
source "$here/ape-deploy-lite-remote.sh"

fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
mkdir -p -- "$fixture/bin" "$fixture/jar/META-INF" \
    "$fixture/jar/BOOT-INF/classes/templates/papers/v2" "$fixture/jar/BOOT-INF/classes/static/css"
touch "$fixture/jar/BOOT-INF/classes/templates/papers/v2/index.html" \
    "$fixture/jar/BOOT-INF/classes/static/css/papers-v2.css"

make_jar() {
    printf 'Manifest-Version: 1.0\r\nImplementation-Version: %s\r\n\r\n' "$1" > "$fixture/jar/META-INF/MANIFEST.MF"
    (cd "$fixture/jar" && zip -qr "$2" META-INF BOOT-INF)
}

old=1.5.2
new=1.5.3
candidate="$fixture/candidate.jar"
make_jar "$old" "$fixture/previous.jar"
make_jar "$new" "$candidate"
make_jar 1.5.4 "$fixture/wrong.jar"
old_sha=$(lite_sha "$fixture/previous.jar")
new_sha=$(lite_sha "$candidate")
size=$(stat -c %s "$candidate")
evidence=$(printf 'synthetic approval\n' | sha256sum); evidence=${evidence%% *}
first_boot=00000000-0000-0000-0000-000000000001
next_boot=00000000-0000-0000-0000-000000000002

cat > "$fixture/bin/systemctl" <<'STUB'
#!/bin/bash
set -euo pipefail
[[ $1 == list-jobs || $2 == ape.service ]]
case $1 in
    show)
        pid=$(cat "$TEST_ROOT/pid")
        state=active; sub=running
        if [[ $pid == 0 ]]; then state=inactive; sub=dead; fi
        printf 'LoadState=loaded\nActiveState=%s\nSubState=%s\nMainPID=%s\nUser=ape-svc\nWorkingDirectory=%s\nControlGroup=/system.slice/ape.service\n' \
            "$state" "$sub" "$pid" "$TEST_ROOT"
        ;;
    list-jobs)
        if [[ -e $TEST_ROOT/job ]]; then printf '10 ape.service start running\n'; fi
        ;;
    stop)
        printf 'stop\n' >> "$TEST_ROOT/actions"
        if [[ $TEST_MODE == stop-error ]]; then exit 1; fi
        if [[ $TEST_MODE == revoke-stop ]] ||
            [[ $TEST_MODE == revoke-rollback && $(cat "$TEST_ROOT/pid") == 301 ]]; then
            (
                flock -n 7
                : > "$TEST_ROOT/allowlist"
            ) 7<"$TEST_ROOT/allowlist.lock"
        fi
        printf '0\n' > "$TEST_ROOT/pid"
        ;;
    start)
        if [[ $TEST_MODE == approval-lock ]]; then
            if flock -n 7; then exit 91; fi 7<"$TEST_ROOT/allowlist.lock"
        fi
        version=$(readlink "$TEST_ROOT/ape.jar")
        printf 'start %s\n' "${version##*/}" >> "$TEST_ROOT/actions"
        if [[ $version == */ape-1.5.3.jar ]]; then
            case $TEST_MODE in
                bad-start|bad-rollback) exit 1 ;;
                unresolved-start) touch "$TEST_ROOT/job"; exit 124 ;;
            esac
            printf '301\n' > "$TEST_ROOT/pid"
        else
            if [[ $TEST_MODE == bad-rollback ]]; then exit 1; fi
            printf '201\n' > "$TEST_ROOT/pid"
        fi
        ;;
    *) exit 90 ;;
esac
STUB
cat > "$fixture/bin/ss" <<'STUB'
#!/bin/bash
pid=$(cat "$TEST_ROOT/pid")
[[ $pid != 0 ]] || exit 0
if [[ $TEST_MODE == foreign-listener && $pid == 301 ]]; then pid=666; fi
printf 'LISTEN 0 100 127.0.0.1:8088 0.0.0.0:* users:(("java",pid=%s,fd=12))\n' "$pid"
STUB
cat > "$fixture/bin/curl" <<'STUB'
#!/bin/bash
set -euo pipefail
[[ $1 == -q && $* != *' --location '* ]]
url=${!#}
pid=$(cat "$TEST_ROOT/pid")
code=200
location=
case $url in
    http://127.0.0.1:8088/papers|http://127.0.0.1:8088/api/papers)
        if [[ $pid == 301 && ( $TEST_MODE == bad-http || $TEST_MODE == revoke-rollback ) ]]; then code=503; fi ;;
    http://127.0.0.1:8088/api/paperLogs)
        code=401
        if [[ $pid == 201 ]]; then code=302; location='/login'; fi
        if [[ $pid == 301 ]]; then
            printf '.\n' >> "$TEST_ROOT/candidate-rounds"
            if [[ $TEST_MODE == revoke-after-start ]]; then
                (flock -n 7; : > "$TEST_ROOT/allowlist") 7<"$TEST_ROOT/allowlist.lock"
            fi
            case $TEST_MODE in
                local-redirect) code=302; location='http://127.0.0.1:8088/login' ;;
                foreign-redirect) code=302; location='http://127.0.0.1:8089/login' ;;
                public-log) code=200 ;;
            esac
        fi
        ;;
    *) exit 90 ;;
esac
printf 'HTTP/1.1 %s\r\n' "$code"
if [[ -n $location ]]; then printf 'LoCaTiOn: %s\r\n' "$location"; fi
printf '\r\n\nAPE_HTTP_STATUS %s\n' "$code"
STUB
cat > "$fixture/bin/df" <<'STUB'
#!/bin/bash
if [[ $TEST_MODE == no-space ]]; then printf 'available\n1\n'; else exec /bin/df "$@"; fi
STUB
cat > "$fixture/bin/mv" <<'STUB'
#!/bin/bash
set -euo pipefail
/bin/mv "$@"
if [[ $TEST_MODE == interrupted && ${!#} == "$TEST_ROOT/ape.jar" ]]; then
    kill -KILL "$PPID"
fi
if [[ $TEST_MODE == revoke-after-switch && ${!#} == "$TEST_ROOT/ape.jar" ]]; then
    # Simulate an administrator bypassing the approval lock between link and start.
    : > "$TEST_ROOT/allowlist"
fi
if [[ $TEST_MODE == die-after-record && ${!#} == "$TEST_ROOT/state/operation" ]] &&
    [[ $(cat "$TEST_ROOT/state/operation") == committed\ * ]]; then
    printf '0\n' > "$TEST_ROOT/pid"
fi
STUB
cat > "$fixture/bin/flock" <<'STUB'
#!/bin/bash
set -euo pipefail
if [[ $TEST_MODE == die-before-record && $1 == -w && $(cat "$TEST_ROOT/pid") == 301 &&
    -f $TEST_ROOT/candidate-rounds && $(wc -l < "$TEST_ROOT/candidate-rounds") -ge 2 ]]; then
    printf '0\n' > "$TEST_ROOT/pid"
fi
exec /usr/bin/flock "$@"
STUB
cat > "$fixture/bin/ssh" <<'STUB'
#!/bin/bash
set -euo pipefail
[[ $1 == -T && $2 == -o && $3 == BatchMode=yes && $5 == StrictHostKeyChecking=yes ]]
while [[ $1 != ape-vps ]]; do shift; done
shift
[[ $1 == sudo && $2 == -n && $3 == -- && $4 == /usr/local/sbin/ape-deploy-lite-remote ]]
shift 4
printf '%s\n' "$*" >> "$TEST_ROOT/ssh"
if [[ $TEST_MODE == sudo-rejected ]]; then exit 1; fi
if [[ $1 == deploy ]]; then
    if [[ $TEST_MODE == replace-local ]]; then printf 'modified\n' > "$TEST_INPUT"; fi
    if [[ $TEST_MODE == binary-transfer-error ]]; then head -c 16 >/dev/null; exit 1; fi
    hash=$(sha256sum | awk '{print $1}')
    [[ $hash == "$3" ]]
else
    [[ -z $(cat) ]]
fi
exit "${TEST_SSH_EXIT:-0}"
STUB
chmod +x "$fixture/bin/"*

setup() {
    export TEST_ROOT="$fixture/$1" TEST_MODE=normal
    mkdir -p "$TEST_ROOT/releases" "$TEST_ROOT/state" "$TEST_ROOT/cgroup" "$TEST_ROOT/proc"/{201,301}
    cp "$fixture/previous.jar" "$TEST_ROOT/releases/ape-$old.jar"
    ln -s "releases/ape-$old.jar" "$TEST_ROOT/ape.jar"
    printf '%s %s %s %s no-schema-change rollback-compatible runtime-no-ddl %s\n' \
        "$old" "$old_sha" "$new" "$new_sha" "$evidence" > "$TEST_ROOT/allowlist"
    printf 'idle\n' > "$TEST_ROOT/state/operation"
    printf '%s\n' "$first_boot" > "$TEST_ROOT/boot-id"
    printf '201\n' > "$TEST_ROOT/pid"
    touch "$TEST_ROOT/actions" "$TEST_ROOT/cgroup/cgroup.procs" "$TEST_ROOT/proc/java" "$TEST_ROOT/allowlist.lock" "$TEST_ROOT/state/lock"
    local pid
    for pid in 201 301; do
        ln -s "$TEST_ROOT/proc/java" "$TEST_ROOT/proc/$pid/exe"
        printf '%s\0' /usr/bin/java -jar "$TEST_ROOT/ape.jar" > "$TEST_ROOT/proc/$pid/cmdline"
        printf '%s (java) S 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 %s\n' "$pid" "$pid" > "$TEST_ROOT/proc/$pid/stat"
        printf 'Uid:\t1200\t1200\t1200\t1200\n' > "$TEST_ROOT/proc/$pid/status"
        printf '1:name=systemd:/system.slice/ape.service\n' > "$TEST_ROOT/proc/$pid/cgroup"
    done
}

remote() {
    PATH="$fixture/bin:$PATH" bash -euo pipefail -c '
        source "$1"
        shift
        LITE_OWNER=$EUID LITE_ROOT=$TEST_ROOT LITE_SERVICE_USER=ape-svc LITE_UNIT=ape.service LITE_PORT=8088
        LITE_RELEASES=$LITE_ROOT/releases LITE_LINK=$LITE_ROOT/ape.jar LITE_STATE=$LITE_ROOT/state
        LITE_RECORD=$LITE_STATE/operation LITE_LOCK=$LITE_STATE/lock LITE_APPROVALS=$LITE_ROOT/allowlist
        LITE_APPROVAL_LOCK=$LITE_ROOT/allowlist.lock LITE_SERVICE_UID=1200 LITE_CGROUP_UNIFIED=0
        LITE_BOOT_ID=$(< "$LITE_ROOT/boot-id")
        LITE_GROUP=/system.slice/ape.service LITE_CGROUP_ROOT=$LITE_ROOT/cgroup LITE_HEALTH_SECONDS=2 LITE_POLL=.02
        LITE_PROC_ROOT=$LITE_ROOT/proc
        lite_run "$@"
    ' lite-test "$here/ape-deploy-lite-remote.sh" "$@" > "$TEST_ROOT/output" 2>&1
}

expect() {
    local expected=$1 rc=0
    shift
    "$@" || rc=$?
    if [[ $rc != "$expected" ]]; then
        cat "$TEST_ROOT/output" >&2
        printf 'expected exit %s, got %s\n' "$expected" "$rc" >&2
        exit 1
    fi
}

deploy() { remote deploy "$new" "$new_sha" "$size" < "$candidate"; }

check_result() {
    local version=$1 phase=$2
    [[ $(readlink -f "$TEST_ROOT/ape.jar") == "$TEST_ROOT/releases/ape-$version.jar" ]]
    [[ $(lite_sha "$TEST_ROOT/releases/ape-$old.jar") == "$old_sha" ]]
    [[ $(lite_sha "$TEST_ROOT/releases/ape-$new.jar") == "$new_sha" ]]
    grep -q "^$phase " "$TEST_ROOT/state/operation"
    remote status
    grep -q "state=$phase active-link=$version service=active" "$TEST_ROOT/output"
}

setup success
deploy
check_result "$new" committed
[[ $(stat -c %a "$TEST_ROOT/releases/ape-$new.jar") == 444 ]]
printf 'PASS success, verified status, retained releases\n'

for mode in no-space unapproved bad-digest bad-version same-version-existing short-upload; do
    setup "$mode"
    case $mode in
        no-space) TEST_MODE=$mode expect 1 deploy ;;
        unapproved) : > "$TEST_ROOT/allowlist"; expect 1 deploy ;;
        bad-digest) expect 1 remote deploy "$new" "$new_sha" "$size" < "$fixture/wrong.jar" ;;
        bad-version)
            other="$fixture/wrong.jar"
            digest=$(lite_sha "$other")
            other_size=$(stat -c %s "$other")
            printf '%s %s %s %s no-schema-change rollback-compatible runtime-no-ddl %s\n' \
                "$old" "$old_sha" "$new" "$digest" "$evidence" > "$TEST_ROOT/allowlist"
            expect 1 remote deploy "$new" "$digest" "$other_size" < "$other"
            ;;
        same-version-existing)
            cp "$fixture/wrong.jar" "$TEST_ROOT/releases/ape-$new.jar"
            expect 1 deploy
            cmp "$fixture/wrong.jar" "$TEST_ROOT/releases/ape-$new.jar"
            ;;
        short-upload) expect 1 remote deploy "$new" "$new_sha" "$size" < /dev/null ;;
    esac
    [[ ! -s $TEST_ROOT/actions && $(< "$TEST_ROOT/state/operation") == idle ]]
    printf 'PASS refused %s before stopping APE\n' "$mode"
done

for mode in bad-start bad-http public-log foreign-redirect foreign-listener wrong-jar-process; do
    setup "$mode"
    if [[ $mode == wrong-jar-process ]]; then
        printf '%s\0' /usr/bin/java -jar "$TEST_ROOT/releases/ape-$old.jar" > "$TEST_ROOT/proc/301/cmdline"
    fi
    TEST_MODE=$mode expect 3 deploy
    check_result "$old" rolled-back
    printf 'PASS rollback after %s\n' "$mode"
done

setup local-redirect
TEST_MODE=local-redirect deploy
check_result "$new" committed
printf 'PASS canonical absolute login redirect\n'

setup stop-error
TEST_MODE=stop-error expect 4 deploy
[[ $(readlink "$TEST_ROOT/ape.jar") == "releases/ape-$old.jar" ]]
expect 4 deploy
remote recover
check_result "$old" rolled-back
printf 'PASS stop error leaves pending state and blocks retry\n'

setup unresolved-start
TEST_MODE=unresolved-start expect 4 deploy
expect 4 remote status
grep -q 'jobs=unconfirmed' "$TEST_ROOT/output"
expect 4 remote recover
rm "$TEST_ROOT/job"
remote recover
check_result "$old" rolled-back
printf 'PASS unresolved systemd job prevents racing recovery\n'

setup killed
TEST_MODE=interrupted expect 137 deploy
grep -q '^pending ' "$TEST_ROOT/state/operation"
expect 4 deploy
remote recover
check_result "$old" rolled-back
printf 'PASS SIGKILL after atomic link replacement, then recovery\n'

setup lock
(
    exec 8>>"$TEST_ROOT/state/lock"
    flock -n 8
    expect 75 deploy
    expect 75 remote status
)
[[ ! -s $TEST_ROOT/actions ]]
printf 'PASS concurrent commands refused\n'

setup revoked
TEST_MODE=stop-error expect 4 deploy
: > "$TEST_ROOT/allowlist"
actions=$(cat "$TEST_ROOT/actions")
expect 4 remote recover
[[ $(cat "$TEST_ROOT/actions") == "$actions" ]]
printf 'PASS revoked compatibility approval blocks recovery mutations\n'

setup failed-recovery
TEST_MODE=bad-rollback expect 4 deploy
grep -q '^pending ' "$TEST_ROOT/state/operation"
expect 4 deploy
remote recover
check_result "$old" rolled-back
printf 'PASS failed rollback stays pending until recovery succeeds\n'

setup corrupt-record
printf 'invalid pending state\n' > "$TEST_ROOT/state/operation"
expect 4 deploy
expect 4 remote status
expect 4 remote recover
[[ ! -s $TEST_ROOT/actions ]]
printf 'PASS corrupt state prevents deployment and recovery mutations\n'

setup local
local_command() { PATH="$fixture/bin:$PATH" "$here/ape-deploy-lite.sh" "$@" > "$TEST_ROOT/output" 2>&1; }
expect 1 local_command "$fixture/absent.jar"
[[ ! -e $TEST_ROOT/ssh ]]
local_command "$candidate"
grep -Fqx "deploy $new $new_sha $size" "$TEST_ROOT/ssh"
TEST_SSH_EXIT=255 expect 255 local_command "$candidate"
grep -q 'Run status' "$TEST_ROOT/output"
[[ $(wc -l < "$TEST_ROOT/ssh") == 2 ]]
local_command status
local_command recover
grep -Fqx status "$TEST_ROOT/ssh"
grep -Fqx recover "$TEST_ROOT/ssh"
printf 'PASS SSH upload, recovery commands and no automatic retry after SSH loss\n'

for mode in revoke-stop revoke-after-switch revoke-rollback; do
    setup "$mode"
    TEST_MODE=$mode expect 4 deploy
    grep -q '^pending ' "$TEST_ROOT/state/operation"
    case $mode in
        revoke-stop) [[ $(cat "$TEST_ROOT/actions") == stop ]] ;;
        revoke-after-switch)
            [[ $(cat "$TEST_ROOT/actions") == stop && $(readlink -f "$TEST_ROOT/ape.jar") == */ape-1.5.3.jar ]] ;;
        revoke-rollback)
            [[ $(cat "$TEST_ROOT/actions") == $'stop\nstart ape-1.5.3.jar\nstop' ]] ;;
    esac
    actions=$(cat "$TEST_ROOT/actions")
    expect 4 remote recover
    [[ $(cat "$TEST_ROOT/actions") == "$actions" ]]
    printf 'PASS approval withdrawal %s stops further starts\n' "$mode"
done

setup revoke-after-start
TEST_MODE=revoke-after-start expect 4 deploy
grep -q '^pending ' "$TEST_ROOT/state/operation"
[[ $(cat "$TEST_ROOT/actions") == $'stop\nstart ape-1.5.3.jar' && $(cat "$TEST_ROOT/pid") == 301 ]]
expect 4 remote recover
[[ $(cat "$TEST_ROOT/actions") == $'stop\nstart ape-1.5.3.jar' ]]
printf 'PASS withdrawal after candidate start blocks commit and automatic rollback\n'

setup approval-lock
TEST_MODE=approval-lock deploy
check_result "$new" committed
revision=$(lite_sha "$TEST_ROOT/allowlist")
grep -Fq " $revision $first_boot" "$TEST_ROOT/state/operation"
printf 'PASS start holds approval lock and journal binds approval revision\n'

setup replaced-approval
TEST_MODE=stop-error expect 4 deploy
sed -i "s/$evidence/$new_sha/" "$TEST_ROOT/allowlist"
expect 4 remote recover
[[ $(cat "$TEST_ROOT/actions") == stop ]]
printf 'PASS a different approval revision does not authorize an in-progress operation\n'

for mode in die-before-record die-after-record; do
    setup "$mode"
    TEST_MODE=$mode expect 3 deploy
    check_result "$old" rolled-back
    printf 'PASS %s results in verified rollback\n' "$mode"
done

setup failed-after-commit
deploy
printf '0\n' > "$TEST_ROOT/pid"
expect 4 remote status
grep -q 'state=committed.*service=inactive' "$TEST_ROOT/output"
remote recover
check_result "$old" rolled-back
printf 'PASS status reports late service loss and recover reopens a committed operation\n'

setup reboot-pending
TEST_MODE=interrupted expect 137 deploy
printf '%s\n' "$next_boot" > "$TEST_ROOT/boot-id"
printf '0\n' > "$TEST_ROOT/pid"
expect 4 remote status
grep -Fq "operation-boot=$first_boot current-boot=$next_boot" "$TEST_ROOT/output"
expect 4 deploy
remote recover
check_result "$old" rolled-back
printf 'PASS simulated reboot detects pending operation and restores previous release\n'
actions=$(cat "$TEST_ROOT/actions")
remote recover
[[ $(cat "$TEST_ROOT/actions") == "$actions" ]]
printf 'PASS repeated recovery leaves healthy previous release running\n'

setup reboot-autostart
TEST_MODE=interrupted expect 137 deploy
printf '%s\n' "$next_boot" > "$TEST_ROOT/boot-id"
printf '301\n' > "$TEST_ROOT/pid"
expect 4 remote status
grep -q 'state=pending.*service=active' "$TEST_ROOT/output"
remote recover
check_result "$old" rolled-back
printf 'PASS pending candidate started by simulated boot remains unconfirmed and can be rolled back\n'

setup lost-record
TEST_MODE=stop-error expect 4 deploy
rm -- "$TEST_ROOT/state/operation"
expect 4 remote status
expect 4 deploy
expect 4 remote recover
[[ $(cat "$TEST_ROOT/actions") == stop ]]
printf 'PASS missing journal blocks status success, deploy and recover\n'

for mode in wrong-cgroup wrong-uid; do
    setup "$mode"
    case $mode in
        wrong-cgroup) printf '1:name=systemd:/system.slice/other.service\n' > "$TEST_ROOT/proc/301/cgroup" ;;
        wrong-uid) printf 'Uid:\t1200\t1201\t1200\t1200\n' > "$TEST_ROOT/proc/301/status" ;;
    esac
    expect 3 deploy
    check_result "$old" rolled-back
    printf 'PASS refuses MainPID with %s\n' "$mode"
done

setup loose-permissions
chmod 0666 -- "$TEST_ROOT/allowlist.lock"
expect 4 deploy
[[ ! -s $TEST_ROOT/actions ]]
printf 'PASS rejects writable approval lock before stopping service\n'

setup migration-archive
migration_jar=$TEST_ROOT/migration.jar
cp "$candidate" "$migration_jar"
mkdir -p "$fixture/jar/BOOT-INF/classes/db/migration"
touch "$fixture/jar/BOOT-INF/classes/db/migration/V1__synthetic.sql"
(cd "$fixture/jar" && zip -q "$migration_jar" BOOT-INF/classes/db/migration/V1__synthetic.sql)
migration_digest=$(lite_sha "$migration_jar")
printf '%s %s %s %s no-schema-change rollback-compatible runtime-no-ddl %s\n' \
    "$old" "$old_sha" "$new" "$migration_digest" "$evidence" > "$TEST_ROOT/allowlist"
migration_size=$(stat -c %s "$migration_jar")
expect 1 remote deploy "$new" "$migration_digest" "$migration_size" < "$migration_jar"
[[ ! -s $TEST_ROOT/actions ]]
printf 'PASS authorized JAR with packaged migration rejected before stopping service\n'

setup snapshot
input=$TEST_ROOT/input.jar
cp "$candidate" "$input"
TEST_MODE=replace-local TEST_INPUT=$input local_command "$input"
grep -Fqx "deploy $new $new_sha $size" "$TEST_ROOT/ssh"
[[ $(lite_sha "$input") != "$new_sha" ]]
printf 'PASS sends verified snapshot after original JAR changes\n'

setup transport-errors
TEST_MODE=sudo-rejected expect 1 local_command "$candidate"
TEST_MODE=binary-transfer-error expect 1 local_command "$candidate"
[[ $(wc -l < "$TEST_ROOT/ssh") == 2 ]]
printf 'PASS wrapper surfaces sudo and stream errors without retries\n'
{ cat "$candidate"; printf X; } > "$TEST_ROOT/oversize.jar"
expect 1 remote deploy "$new" "$new_sha" "$size" < "$TEST_ROOT/oversize.jar"
[[ ! -s $TEST_ROOT/actions ]]
printf 'PASS oversized binary stream rejected before stopping service\n'
