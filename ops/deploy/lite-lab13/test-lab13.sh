#!/bin/bash
# shellcheck disable=SC1090,SC1091,SC2016,SC2034,SC2317
set -euo pipefail
export LC_ALL=C
umask 077
[[ $# == 0 || ( $# == 1 && ( $1 == --baseline || $1 == --previous ) ) ]] || exit 2
suite=${1:-full}
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
export FIXTURE
FIXTURE=$(mktemp -d)
trap 'rm -rf -- "$FIXTURE"' EXIT
"$here/build-bundle.sh" "$FIXTURE/bundle"
source "$FIXTURE/bundle/ape-deploy-lite-lab13-remote"
declare -f lite_wait_healthy > "$FIXTURE/health-function"
export PATH="$FIXTURE/bin:$PATH"
mkdir "$FIXTURE/bin" "$FIXTURE/releases" "$FIXTURE/state" "$FIXTURE/run" "$FIXTURE/cgroup"
export TEST_UID TEST_GID
TEST_UID=$(id -u)
TEST_GID=$(id -g)
cat > "$FIXTURE/settings" <<'SETTINGS'
LITE_ROOT=$FIXTURE
LITE_RELEASES=$FIXTURE/releases
LITE_LINK=$FIXTURE/ape.jar
LITE_STATE=$FIXTURE/state
LITE_RECORD=$LITE_STATE/operation
LITE_LOCK=$LITE_STATE/lock
LITE_APPROVAL_LOCK=$FIXTURE/allowlist.lock
LITE_APPROVALS=$FIXTURE/allowlist
LITE_OWNER=$TEST_UID
LAB_GROUP=$TEST_GID
LAB_BASELINE=$FIXTURE/baseline
LAB_CONF=$FIXTURE/db
LAB_DB_IDENTITY=$FIXTURE/db/mysql.identity.tsv
LITE_PORT=18089
LAB_RUN=$FIXTURE/run
LAB_PERMIT=$LAB_RUN/permit
LAB_RECEIPT=$LAB_RUN/receipt
LITE_SERVICE_USER=ape-lab13-svc
LITE_PROC_ROOT=/proc
LITE_BOOT_ID=00000000-0000-0000-0000-000000000001
LITE_CGROUP_ROOT=$FIXTURE/cgroup
LITE_UNIT=ape-deploy-lite-lab13.service

sql_audit_gid() { id -g; }

lite_verify_release() { [[ $(lite_sha "$(lite_release "$1")") == "$2" ]]; }
lite_no_jobs() { return 0; }
lite_unit() {
    main_pid=0 active_state=inactive
    if [[ -e $FIXTURE/java-started ]]; then main_pid=301 active_state=active; fi
    if [[ -e $FIXTURE/wait-status ]]; then
        touch "$FIXTURE/status-holds-lock"
        for ((count=0; count<200; count++)); do
            [[ ! -e $FIXTURE/wait-status ]] && return 0
            sleep .02
        done
        return 1
    fi
    return 0
}
lite_process() { [[ -e $FIXTURE/java-started ]] && echo 301:1000; }
lite_down() { [[ ! -e $FIXTURE/java-started ]]; }
lite_wait_healthy() {
    healthy_identity=$(lite_process)
}
SETTINGS
source "$FIXTURE/settings"

reject() {
    if "$@"; then
        printf 'unexpected acceptance by %s\n' "$1" >&2
        exit 1
    fi
}

run_controller() (lite_run "$@")

cat > "$FIXTURE/bin/systemctl" <<'MOCK'
#!/bin/bash
set -euo pipefail
source "$FIXTURE/bundle/ape-deploy-lite-lab13-remote"
source "$FIXTURE/settings"
case $1 in
    stop) rm -f -- "$FIXTURE/java-started" ;;
    start)
        lab_guard prepare
        echo guard >> "$FIXTURE/events"
        if [[ -e $FIXTURE/pause-readiness ]]; then
            touch "$FIXTURE/readiness-paused"
            for ((attempt=0; attempt<300; attempt++)); do
                [[ -e $FIXTURE/resume-readiness ]] && break
                sleep .02
            done
            [[ -e $FIXTURE/resume-readiness ]] || exit 93
        fi
        if [[ -e $FIXTURE/mysql-unavailable ]]; then exit 1; fi
        if ! lab_guard verify; then
            echo denied >> "$FIXTURE/events"
            exit 1
        fi
        echo java >> "$FIXTURE/events"
        touch "$FIXTURE/java-started"
        ;;
    *) exit 91 ;;
esac
MOCK
cat > "$FIXTURE/bin/runuser" <<'MOCK'
#!/bin/bash
set -euo pipefail
[[ $1 == -u && $2 == ape-lab13-svc && $3 == -- ]]
if [[ -e $FIXTURE/deny-service-access ]]; then exit 1; fi
shift 3
exec "$@"
MOCK
chmod +x "$FIXTURE/bin/"{systemctl,runuser}
chmod 0755 "$LITE_ROOT" "$LITE_RELEASES"
touch "$LITE_LOCK" "$LITE_APPROVAL_LOCK" "$LITE_CGROUP_ROOT/cgroup.procs"
printf '%s\n' old > "$(lite_release 0.13.1)"
printf '%s\n' new > "$(lite_release 0.13.2)"
chmod 0444 "$LITE_RELEASES/"*.jar
old_version=0.13.1
new_version=0.13.2
old_sha=$(lite_sha "$(lite_release "$old_version")")
new_sha=$(lite_sha "$(lite_release "$new_version")")
printf '%s %s\n' "$old_version" "$old_sha" > "$LAB_BASELINE"
mkdir -p "$LAB_CONF/migrations/"{A,B} "$LAB_CONF/pair-evidence"
chmod 0755 "$LAB_CONF"
chmod 0750 "$LAB_CONF/migrations" "$LAB_CONF/migrations/"{A,B}
for release in A B; do
    printf '%s\n' 'SELECT 1;' > "$LAB_CONF/migrations/$release/V1__fixture.sql"
    chmod 0640 "$LAB_CONF/migrations/$release/V1__fixture.sql"
    sql_manifest "$LAB_CONF" "$release" "$LITE_OWNER" "$LAB_GROUP" show > "$LAB_CONF/sql-$release.manifest"
    chmod 0640 "$LAB_CONF/sql-$release.manifest"
done
printf 'sql-manifests-v1 %s %s %s %s %s %s\n' "$old_version" "$old_sha" "$new_version" "$new_sha" \
    "$(lite_sha "$LAB_CONF/sql-A.manifest")" "$(lite_sha "$LAB_CONF/sql-B.manifest")" > "$FIXTURE/pair-evidence"
evidence=$(lite_sha "$FIXTURE/pair-evidence")
mv -- "$FIXTURE/pair-evidence" "$LAB_CONF/pair-evidence/$evidence.txt"
printf '%s %s %s %s no-schema-change rollback-compatible runtime-no-ddl %s\n' \
    "$old_version" "$old_sha" "$new_version" "$new_sha" "$evidence" > "$LITE_APPROVALS"
ln -s "$(lite_release "$old_version")" "$LITE_LINK"
printf 'idle\n' > "$LITE_RECORD"

touch "$FIXTURE/wait-status"
(lite_run status || [[ $? == 4 ]]) > "$FIXTURE/status-output" 2>&1 &
status_pid=$!
for ((count=0; count<200; count++)); do
    [[ ! -e $FIXTURE/status-holds-lock ]] || break
    sleep .02
done
[[ -e $FIXTURE/status-holds-lock ]]
systemctl start "$LITE_UNIT"
kill -0 "$status_pid"
rm -- "$FIXTURE/wait-status"
wait "$status_pid"
printf 'PASS shared status overlaps systemctl start and guard\n'
rm -- "$FIXTURE/java-started"

approval_revision=
operation_boot=$LITE_BOOT_ID
lite_authorized
lite_save_state pending

(
    exec 9<"$LITE_LOCK" 8<"$LITE_APPROVAL_LOCK"
    flock -x 9
    flock -x 8
    owner=$BASHPID
    ticks=$(lab_controller_start "$owner")
    lab_controller_owns_locks "$owner" "$ticks"
    lab_issue_permit
    ( LITE_BOOT_ID=00000000-0000-0000-0000-000000000002; reject lab_guard_pending )
    systemctl start "$LITE_UNIT" 8<&- 9>&-
    [[ ! -e $LAB_PERMIT ]]
    reject lab_guard_pending
)
printf 'PASS pending guard checks live lock descriptors and consumes permit once\n'
rm -- "$FIXTURE/java-started"

(
    exec 9<"$LITE_LOCK" 8<"$LITE_APPROVAL_LOCK"
    flock -x 9
    flock -x 8
    lab_issue_permit
    # A distinct process locks the same approval inode after this controller drops it.
    flock -u 8
    exec 8<&-
    (
        exec 7<"$LITE_APPROVAL_LOCK" 9<&-
        flock -x 7
        touch "$FIXTURE/other-owner"
        sleep 2
    ) &
    other=$!
    until [[ -e $FIXTURE/other-owner ]]; do sleep .02; done
    exec 8<"$LITE_APPROVAL_LOCK"
    reject lab_guard_pending
    wait "$other"
)
[[ ! -e $FIXTURE/java-started ]]
printf 'PASS rejects approval lock held by another process on same inode\n'

(
    exec 9<"$LITE_LOCK" 8<"$LITE_APPROVAL_LOCK"
    flock -x 9
    flock -x 8
    lab_issue_permit
    flock -s 9
    reject lab_guard_pending
)
printf 'PASS rejects shared operation lock for pending permit\n'

chmod 0755 "$LAB_RUN"
reject lab_guard
chmod 0700 "$LAB_RUN"
mv -- "$LAB_RUN" "$FIXTURE/run-old"
reject lab_guard
mkdir -m 0700 "$LAB_RUN"
LITE_BOOT_ID=00000000-0000-0000-0000-000000000002
export TEST_BOOT_ID=$LITE_BOOT_ID
# Make mocked systemctl see the same new boot.
printf '\nLITE_BOOT_ID=${TEST_BOOT_ID:-$LITE_BOOT_ID}\n' >> "$FIXTURE/settings"
reject lab_guard
printf 'PASS missing or unsafe /run refused; recreated directory has no pre-reboot permit\n'

touch "$FIXTURE/mysql-unavailable"
: > "$FIXTURE/events"
rc=0
(lite_run recover) > "$FIXTURE/recover-output" 2>&1 || rc=$?
if [[ $rc != 4 ]]; then cat "$FIXTURE/recover-output" >&2; exit 1; fi
grep -q '^pending ' "$LITE_RECORD"
[[ ! -e $LAB_PERMIT && ! -e $FIXTURE/java-started && $(cat "$FIXTURE/events") == guard ]]
rm -- "$FIXTURE/mysql-unavailable"
(lite_run recover) > "$FIXTURE/recover-output" 2>&1 || { cat "$FIXTURE/recover-output" >&2; exit 1; }
grep -q '^rolled-back ' "$LITE_RECORD"
[[ ! -e $LAB_PERMIT && -e $FIXTURE/java-started && $(cat "$FIXTURE/events") == $'guard\nguard\njava' ]]
printf 'PASS mysql-ready failure leaves pending and retry issues a fresh permit\n'

mkdir -p "$FIXTURE/tools/drivers" "$FIXTURE/tools/lib/flyway"
printf '%s\n' 'test-only JDBC fixture' > "$FIXTURE/tools/drivers/mysql-connector-j-8.3.0.jar"
printf '%s\n' 'test-only CLI fixture' > "$FIXTURE/tools/lib/flyway/flyway-commandline-10.22.0.jar"
fixture_driver=$(sha256sum < "$FIXTURE/tools/drivers/mysql-connector-j-8.3.0.jar")
fixture_driver=${fixture_driver%% *}
fixture_cli=$(sha256sum < "$FIXTURE/tools/lib/flyway/flyway-commandline-10.22.0.jar")
fixture_cli=${fixture_cli%% *}
printf '5.7.42\t00000000-0000-0000-0000-000000000013\t13309\tape_lite_lab13\tlabapp@localhost\tfixture13\n' > "$LAB_DB_IDENTITY"
sed 's/labapp@localhost/labaudit@127.0.0.1/' "$LAB_DB_IDENTITY" > "$FIXTURE/db/mysql.history.identity.tsv"
printf '[client]\nuser=labapp\npassword=fixture-only\n' > "$FIXTURE/db/mysql.cnf"
printf '[client]\nuser=labaudit\npassword=audit-fixture-only\n' > "$FIXTURE/db/mysql.history.cnf"
for release in A B; do
    printf 'flyway.user=labaudit\nflyway.password=audit-fixture-only\nflyway.locations=filesystem:%s/migrations/%s\n' "$FIXTURE/db" "$release" > "$FIXTURE/db/flyway-$release.conf"
done
chmod 0640 "$FIXTURE/db/mysql.cnf"
printf 'paper_catalog\n' > "$FIXTURE/db/mysql.runtime-tables.txt"
chmod 0640 "$FIXTURE/db/mysql.runtime-tables.txt"
cat > "$FIXTURE/db/mysql.grants.tsv" <<'GRANTS'
GRANT SELECT ON `ape_lite_lab13`.`lab_identity` TO `labapp`@`localhost`
GRANT SELECT, INSERT, UPDATE, DELETE ON `ape_lite_lab13`.`paper_catalog` TO `labapp`@`localhost`
GRANT USAGE ON *.* TO `labapp`@`localhost`
GRANTS
chmod 0640 "$LAB_DB_IDENTITY" "$FIXTURE/db/mysql.grants.tsv"
chmod 0640 "$FIXTURE/db/mysql.history.cnf" "$FIXTURE/db/mysql.history.identity.tsv" "$FIXTURE/db/"flyway-?.conf
cp "$FIXTURE/db/mysql.grants.tsv" "$FIXTURE/db/observed-grants"
cp "$LAB_DB_IDENTITY" "$FIXTURE/db/observed-identity"
cp "$FIXTURE/db/mysql.history.identity.tsv" "$FIXTURE/db/observed-audit-identity"
cat > "$FIXTURE/db/observed-audit-grants" <<'GRANTS'
GRANT SELECT ON `ape\_lite\_lab13`.* TO `labaudit`@`127.0.0.1`
GRANT USAGE ON *.* TO `labaudit`@`127.0.0.1`
GRANTS
printf 'initial history\n' > "$FIXTURE/db/rows"
cat > "$FIXTURE/bin/mysql" <<'MOCK'
#!/bin/bash
set -euo pipefail
FIXTURE=$(dirname -- "$(dirname -- "$0")")
touch "$FIXTURE/mysql-called"
case ${!#} in
    *'SHOW GRANTS'*)
        [[ $* == *'--host=127.0.0.1'* && $* == *'--database=ape_lite_lab13'* && $* != *'fixture-only'* ]]
        if [[ $* == *'--user=labapp'* ]]; then
            cmp "$FIXTURE/db/mysql.cnf" /proc/self/fd/7
            cat "$FIXTURE/db/observed-identity" "$FIXTURE/db/observed-grants"
        else
            [[ $* == *'--user=labaudit'* ]]
            cmp "$FIXTURE/db/mysql.history.cnf" /proc/self/fd/7
            cat "$FIXTURE/db/observed-audit-identity" "$FIXTURE/db/observed-audit-grants"
        fi
        ;;
    *flyway_schema_history*)
        [[ $* == *'--user=labaudit'* ]]
        cmp "$FIXTURE/db/mysql.history.cnf" /proc/self/fd/7
        cat "$FIXTURE/db/rows"
        ;;
    *) exit 1 ;;
esac
MOCK
cat > "$FIXTURE/tools/flyway" <<'MOCK'
#!/bin/bash
set -euo pipefail
FIXTURE=$(dirname -- "$(dirname -- "$0")")
touch "$FIXTURE/flyway-called"
if [[ $* == -v ]]; then
    if [[ -e $FIXTURE/wrong-flyway-version ]]; then echo 'Flyway OSS Edition 10.22.1 by Redgate'
    else echo 'Flyway OSS Edition 10.22.0 by Redgate'; fi
    exit 0
fi
[[ $* == *'-configFiles=-'* && $* == *'-user=labaudit'* && $* != *'fixture-only'* ]]
[[ " $* " == *' -validateMigrationNaming=true '* && " $* " == *' -skipDefaultCallbacks=true '* && " $* " == *' -callbacks= '* ]]
IFS= read -r user
IFS= read -r password
IFS= read -r location
[[ $user == flyway.user=labaudit && $password == flyway.password=audit-fixture-only ]]
release=${location##*/}
[[ $location == "flyway.locations=filesystem:$FIXTURE/db/migrations/$release" && ( $release == A || $release == B ) ]]
case ${!#} in
    info)
        state=Success
        if [[ $release == B && -e $FIXTURE/db/pending ]]; then state=Pending; fi
        printf '{"operation":"info","schemaName":"ape_lite_lab13","migrations":[{"state":"%s"}]}\n' "$state"
        ;;
    validate)
        valid=true
        if [[ -e $FIXTURE/db/checksum-mismatch ]]; then valid=false; fi
        printf '{"operation":"validate","validationSuccessful":%s}\n' "$valid"
        ;;
    *) exit 1 ;;
esac
MOCK
cat > "$FIXTURE/bin/ss" <<'MOCK'
#!/bin/bash
FIXTURE=$(dirname -- "$(dirname -- "$0")")
if [[ -e $FIXTURE/db/listeners ]]; then cat "$FIXTURE/db/listeners"; exit; fi
echo 'LISTEN 0 128 127.0.0.1:13309 0.0.0.0:*'
MOCK
cat > "$FIXTURE/bin/java" <<'MOCK'
#!/bin/bash
set -euo pipefail
FIXTURE=$(dirname -- "$(dirname -- "$0")")
[[ $SPRING_DATASOURCE_URL == jdbc:mysql://127.0.0.1:13309/ape_lite_lab13 &&
   $SPRING_DATASOURCE_USERNAME == labapp && $SPRING_DATASOURCE_PASSWORD == fixture-only &&
   $SPRING_DATASOURCE_HIKARI_JDBC_URL == "$SPRING_DATASOURCE_URL" &&
   $# == 2 && $1 == -jar && $2 == /opt/ape-lite-lab13/ape.jar ]]
touch "$FIXTURE/jdbc-config-checked"
MOCK
chmod +x "$FIXTURE/bin/"{mysql,ss,java} "$FIXTURE/tools/flyway"
fixture_launcher=$(sha256sum < "$FIXTURE/tools/flyway")
fixture_launcher=${fixture_launcher%% *}
pin_toolchain() {
    (cd "$FIXTURE/tools" && sha256sum flyway drivers/mysql-connector-j-8.3.0.jar lib/flyway/flyway-commandline-10.22.0.jar) > "$FIXTURE/db/flyway-toolchain.sha256"
}
pin_toolchain
chmod 0640 "$FIXTURE/db/flyway-toolchain.sha256"
sed -e "s|^conf=.*|conf=$FIXTURE/db|" -e "s| 4 mysql | 4 $FIXTURE/bin/mysql |" \
    -e "s| HOME=/nonexistent mysql | HOME=/nonexistent $FIXTURE/bin/mysql |" \
    -e 's/id -g ape-lab13-svc/id -g/' -e 's/id -u ape-lab13-svc/id -u/' -e 's/"0:\$group:640"/"$EUID:$group:640"/' \
    -e 's/0:0:755/"$EUID:$(id -g):755"/' -e 's/getent group ape-lab13-audit | cut -d: -f3/id -g/' \
    -e 's/"$release" 0 "$group"/"$release" "$EUID" "$group"/' -e 's/"$2" 0 "$group"/"$2" "$EUID" "$group"/' \
    -e 's/-uid 0/-uid "$EUID"/g' -e 's/-gid 0/-gid "$(id -g)"/g' \
    -e 's/SECONDS + 25/SECONDS + 2/' -e 's/^            sleep 1$/            sleep .02/' \
    -e "s|exec /usr/bin/java|exec $FIXTURE/bin/java|" \
    -e "s|^    ss -H|    $FIXTURE/bin/ss -H|" \
    -e "s|^toolchain=.*|toolchain=$FIXTURE/tools|" -e "s|^driver_sha=.*|driver_sha=$fixture_driver|" \
    -e "s|^launcher_sha=.*|launcher_sha=$fixture_launcher|" -e "s|^cli_sha=.*|cli_sha=$fixture_cli|" \
    "$FIXTURE/bundle/ape-lite-lab13-db" > "$FIXTURE/db-check"
bash "$FIXTURE/db-check" preflight
bash "$FIXTURE/db-check" ready
bash "$FIXTURE/db-check" launch
[[ -e $FIXTURE/jdbc-config-checked ]]
printf 'PASS readiness and Java launch use the same credentials and fixed database\n'
chmod 0660 "$FIXTURE/db/mysql.grants.tsv"
reject bash "$FIXTURE/db-check" ready
chmod 0640 "$FIXTURE/db/mysql.grants.tsv"
sed 's/labapp@localhost/other@localhost/' "$LAB_DB_IDENTITY" > "$FIXTURE/db/observed-identity"
reject bash "$FIXTURE/db-check" preflight
cp "$LAB_DB_IDENTITY" "$FIXTURE/db/observed-identity"
cp "$FIXTURE/db/mysql.cnf" "$FIXTURE/db/config-backup"
printf 'host=unexpected\n' >> "$FIXTURE/db/mysql.cnf"
reject bash "$FIXTURE/db-check" launch
cat "$FIXTURE/db/config-backup" > "$FIXTURE/db/mysql.cnf"
[[ -e $FIXTURE/jdbc-config-checked ]]
printf 'PASS refuses mismatched SQL account and extra datasource options\n'
cp "$FIXTURE/db/mysql.grants.tsv" "$FIXTURE/db/grants-backup"
chmod 0640 "$FIXTURE/db/grants-backup"
printf 'GRANT CREATE ON *.* TO `labapp`@`localhost`\n' >> "$FIXTURE/db/observed-grants"
sort "$FIXTURE/db/observed-grants" > "$FIXTURE/db/mysql.grants.tsv"
rm -- "$FIXTURE/jdbc-config-checked"
reject bash "$FIXTURE/db-check" launch
reject bash "$FIXTURE/db-check" ready
[[ ! -e $FIXTURE/jdbc-config-checked ]]
sed 's/`ape_lite_lab13`\.`paper_catalog`/`ape_lite_lab13`.*/' "$FIXTURE/db/grants-backup" > "$FIXTURE/db/observed-grants"
sort "$FIXTURE/db/observed-grants" > "$FIXTURE/db/mysql.grants.tsv"
reject bash "$FIXTURE/db-check" preflight
mv -- "$FIXTURE/db/grants-backup" "$FIXTURE/db/mysql.grants.tsv"
cp "$FIXTURE/db/mysql.grants.tsv" "$FIXTURE/db/observed-grants"
printf 'PASS rejects DDL and wildcard schema even when pinned grant output matches\n'
history=$(bash "$FIXTURE/db-check" history)
for release in A B A B; do
    bash "$FIXTURE/db-check" compare-history "$history"
done
printf 'PASS Flyway validation accepts unchanged history across four checkpoints\n'
touch "$FIXTURE/db/pending"
reject bash "$FIXTURE/db-check" compare-history "$history"
rm -- "$FIXTURE/db/pending"
touch "$FIXTURE/db/checksum-mismatch"
reject bash "$FIXTURE/db-check" compare-history "$history"
rm -- "$FIXTURE/db/checksum-mismatch"
printf 'drift\n' >> "$FIXTURE/db/rows"
reject bash "$FIXTURE/db-check" compare-history "$history"
printf 'PASS refuses pending migration, failed validation or changes to history\n'

cat > "$FIXTURE/bin/curl" <<'MOCK'
#!/bin/bash
while [[ $# -gt 0 ]]; do
    if [[ $1 == -o ]]; then
        cp "$FIXTURE/http-body" "$2"
        printf '200'
        exit 0
    fi
    shift
done
exit 1
MOCK
chmod +x "$FIXTURE/bin/curl"
http_body() {
    printf '{"labRelease":"%s","labDatabase":{"serverUuid":"00000000-0000-0000-0000-000000000013","port":13309,"schema":"%s","currentUser":"labapp@localhost","marker":"fixture13"}}\n' \
        "$1" "$2" > "$FIXTURE/http-body"
}

(
    exec 9<"$LITE_LOCK"
    flock -x 9
    lite_read_state
    lite_save_state pending
    lite_switch "$new_version"
    source "$FIXTURE/health-function"
    lite_http() { return 0; }
    LITE_HEALTH_SECONDS=1 LITE_POLL=.02
    http_body "$old_version" ape_lite_lab13
    reject lite_finish committed "$new_version" "$new_sha"
    grep -q '^pending ' "$LITE_RECORD"
    http_body "$new_version" wrong_schema
    reject lite_finish committed "$new_version" "$new_sha"
    grep -q '^pending ' "$LITE_RECORD"
    http_body "$new_version" ape_lite_lab13
    LITE_HEALTH_SECONDS=30
    lite_finish committed "$new_version" "$new_sha"
    grep -q '^committed ' "$LITE_RECORD"
)
printf 'PASS wrong release or JDBC identity cannot be committed even with HTTP 200\n'
[[ $suite != --baseline ]] || exit 0

cp "$FIXTURE/db/observed-audit-grants" "$FIXTURE/db/audit-grants-backup"
for bad_grant in \
    'GRANT UPDATE ON `ape\_lite\_lab13`.* TO `labaudit`@`127.0.0.1`' \
    'GRANT SELECT ON *.* TO `labaudit`@`127.0.0.1`' \
    'GRANT SELECT ON `ape\_lite\_lab13`.* TO `labaudit`@`127.0.0.1` WITH GRANT OPTION'; do
    { cat "$FIXTURE/db/audit-grants-backup"; printf '%s\n' "$bad_grant"; } > "$FIXTURE/db/observed-audit-grants"
    reject bash "$FIXTURE/db-check" history
done
cp "$FIXTURE/db/audit-grants-backup" "$FIXTURE/db/observed-audit-grants"
printf 'PASS rejects global SELECT, writes and grant option for Flyway auditor\n'

for sample in "$FIXTURE/db/flyway-A.conf" "$FIXTURE/db/flyway-B.conf"; do
    cp "$sample" "$FIXTURE/profile-backup"
    sed 's/^flyway.user=.*/flyway.user=another/' "$FIXTURE/profile-backup" > "$sample"
    reject bash "$FIXTURE/db-check" history
    sed 's/^flyway.password=.*/flyway.password=another/' "$FIXTURE/profile-backup" > "$sample"
    reject bash "$FIXTURE/db-check" history
    cat "$FIXTURE/profile-backup" > "$sample"
done
printf 'PASS rejects different user or password in either Flyway profile\n'

for sample in "$FIXTURE/db/"{mysql.history.cnf,mysql.history.identity.tsv,flyway-A.conf,flyway-B.conf,flyway-toolchain.sha256}; do
    chmod 0660 "$sample"
    reject bash "$FIXTURE/db-check" history
    chmod 0640 "$sample"
    mv -- "$sample" "$sample.original"
    ln -s "$sample.original" "$sample"
    reject bash "$FIXTURE/db-check" history
    mv -Tf -- "$sample.original" "$sample"
done
printf 'PASS rejects group-writable and symlinked audit configuration files\n'

for observed in observed-identity observed-audit-identity; do
    if [[ $observed == observed-identity ]]; then expected=$LAB_DB_IDENTITY; operation=preflight
    else expected=$FIXTURE/db/mysql.history.identity.tsv; operation=history; fi
    sed 's/^5\.7\.42/5.7.41/' "$expected" > "$FIXTURE/wrong-version"
    cat "$FIXTURE/wrong-version" > "$expected"
    cat "$FIXTURE/wrong-version" > "$FIXTURE/db/$observed"
    reject bash "$FIXTURE/db-check" "$operation"
    sed 's/^5\.7\.41/5.7.42/' "$FIXTURE/wrong-version" > "$expected"
    cp "$expected" "$FIXTURE/db/$observed"
done
printf 'PASS both SQL sessions refuse a server version matching a wrong identity fixture\n'

cat > "$FIXTURE/bin/curl" <<'MOCK'
#!/bin/bash
set -euo pipefail
accept='' output='' url=${!#}
while [[ $# -gt 0 ]]; do
    case $1 in
        -o) output=$2; shift ;;
        -H) accept=${2#Accept: }; shift ;;
    esac
    shift
done
case $url in
    */api/papers)
        cp "$FIXTURE/http-body" "$output"
        printf '200'
        ;;
    */papers)
        printf 'HTTP/1.1 200\r\n\r\nAPE_HTTP_STATUS 200\n'
        ;;
    */api/paperLogs)
        [[ $accept == '*/*' || $accept == application/json ]]
        printf '%s\n' "$accept" >> "$FIXTURE/log-accepts"
        if [[ $accept == "$(< "$FIXTURE/insecure-accept")" ]]; then
            printf 'HTTP/1.1 200\r\n\r\nAPE_HTTP_STATUS 200\n'
        elif [[ $accept == application/json ]]; then
            printf 'HTTP/1.1 302\r\nLocation: /login\r\n\r\nAPE_HTTP_STATUS 302\n'
        else
            printf 'HTTP/1.1 401\r\n\r\nAPE_HTTP_STATUS 401\n'
        fi
        ;;
    *) exit 1 ;;
esac
MOCK

for accept in '*/*' application/json; do
    (
        exec 9<"$LITE_LOCK"
        flock -x 9
        lite_read_state
        lite_save_state pending
        source "$FIXTURE/health-function"
        LITE_HEALTH_SECONDS=1 LITE_POLL=.02
        printf '%s\n' "$accept" > "$FIXTURE/insecure-accept"
        lite_switch "$new_version"
        http_body "$new_version" ape_lite_lab13
        reject lite_finish committed "$new_version" "$new_sha"
        grep -q '^pending ' "$LITE_RECORD"
        lite_switch "$old_version"
        http_body "$old_version" ape_lite_lab13
        reject lite_finish rolled-back "$old_version" "$old_sha"
        grep -q '^pending ' "$LITE_RECORD"
        : > "$FIXTURE/insecure-accept"
        : > "$FIXTURE/log-accepts"
        LITE_HEALTH_SECONDS=30
        lite_finish rolled-back "$old_version" "$old_sha"
        grep -q '^rolled-back ' "$LITE_RECORD"
        [[ $(grep -Fxc '*/*' "$FIXTURE/log-accepts") == 2 ]]
        [[ $(grep -Fxc 'application/json' "$FIXTURE/log-accepts") == 2 ]]
    )
    printf 'PASS health rejects paperLogs 200 for Accept %s before commit and rollback confirmation\n' "$accept"
done

before=$(sha256sum "$LITE_RECORD" "$LITE_APPROVALS" "$LITE_RELEASES/"*.jar)
target=$(readlink "$LITE_LINK")
mv -- "$LITE_LOCK" "$FIXTURE/original-lock"
reject run_controller status
reject run_controller recover
reject run_controller deploy 0.13.3 "$new_sha" 100
[[ ! -e $LITE_LOCK && ! -L $LITE_LOCK && $(readlink "$LITE_LINK") == "$target" &&
   $(sha256sum "$LITE_RECORD" "$LITE_APPROVALS" "$LITE_RELEASES/"*.jar) == "$before" ]]
mv -- "$FIXTURE/original-lock" "$LITE_LOCK"
printf 'PASS missing operation lock fails without new inode or other changes\n'

lab_release_access "$(lite_release "$old_version")" "$(lite_release "$new_version")"
touch "$FIXTURE/deny-service-access"
reject lab_release_access "$(lite_release "$old_version")" "$(lite_release "$new_version")"
rm -- "$FIXTURE/deny-service-access"
chmod 0711 "$LITE_RELEASES"
reject lab_release_access "$(lite_release "$old_version")" "$(lite_release "$new_version")"
chmod 0755 "$LITE_RELEASES"
chmod 0644 "$(lite_release "$new_version")"
reject lab_release_access "$(lite_release "$old_version")" "$(lite_release "$new_version")"
chmod 0444 "$(lite_release "$new_version")"
printf 'PASS release checks run as service account and reject noncanonical access\n'

for bind in 0.0.0.0:13309 127.0.0.2:13309; do
    printf 'LISTEN 0 128 %s 0.0.0.0:*\n' "$bind" > "$FIXTURE/db/listeners"
    reject bash "$FIXTURE/db-check" ready
    reject bash "$FIXTURE/db-check" launch
done
printf 'LISTEN 0 128 127.0.0.1:13309 0.0.0.0:*\nLISTEN 0 128 192.0.2.1:13309 0.0.0.0:*\n' > "$FIXTURE/db/listeners"
reject bash "$FIXTURE/db-check" launch
rm -- "$FIXTURE/db/listeners"
printf 'PASS readiness and launch require a single listener at exact MySQL loopback\n'

sql="$FIXTURE/db/migrations/A/V1__fixture.sql"
chmod 0660 "$sql"
reject bash "$FIXTURE/db-check" history
chmod 0640 "$sql"
mv -- "$sql" "$FIXTURE/saved.sql"
ln -s "$FIXTURE/saved.sql" "$sql"
reject bash "$FIXTURE/db-check" history
mv -Tf -- "$FIXTURE/saved.sql" "$sql"
mv -- "$FIXTURE/db/migrations/B" "$FIXTURE/saved-migrations"
ln -s "$FIXTURE/saved-migrations" "$FIXTURE/db/migrations/B"
reject bash "$FIXTURE/db-check" history
rm -- "$FIXTURE/db/migrations/B"
mv -- "$FIXTURE/saved-migrations" "$FIXTURE/db/migrations/B"
chmod 0770 "$FIXTURE/db/migrations/B"
reject bash "$FIXTURE/db-check" history
chmod 0750 "$FIXTURE/db/migrations/B"
printf 'PASS migration trees reject unsafe modes and linked SQL or directories\n'

cp "$FIXTURE/tools/flyway" "$FIXTURE/version-fixture"
printf '\n# content differs\n' >> "$FIXTURE/tools/flyway"
reject bash "$FIXTURE/db-check" history
pin_toolchain
reject bash "$FIXTURE/db-check" history
cat "$FIXTURE/version-fixture" > "$FIXTURE/tools/flyway"
pin_toolchain
touch "$FIXTURE/wrong-flyway-version"
reject bash "$FIXTURE/db-check" history
rm -- "$FIXTURE/wrong-flyway-version"
cli="$FIXTURE/tools/lib/flyway/flyway-commandline-10.22.0.jar"
cat "$cli" > "$FIXTURE/cli-backup"
printf 'same name, different CLI\n' > "$cli"
pin_toolchain
reject bash "$FIXTURE/db-check" history
cat "$FIXTURE/cli-backup" > "$cli"
driver="$FIXTURE/tools/drivers/mysql-connector-j-8.3.0.jar"
cat "$driver" > "$FIXTURE/driver-backup"
printf 'same name, different driver\n' > "$driver"
pin_toolchain
reject bash "$FIXTURE/db-check" history
cat "$FIXTURE/driver-backup" > "$driver"
pin_toolchain
bash "$FIXTURE/db-check" history > /dev/null
printf 'PASS pinned CLI checksum and version and independent JDBC checksum block drift\n'

cp "$LITE_APPROVALS" "$FIXTURE/valid-approval"
for withdrawal in no yes; do
    lite_read_state
    lite_save_state pending
    rm -f -- "$FIXTURE/"{java-started,readiness-paused,resume-readiness}
    touch "$FIXTURE/pause-readiness"
    : > "$FIXTURE/events"
    (lite_run recover) >"$FIXTURE/sigkill-output" 2>&1 &
    controller=$!
    for ((attempt=0; attempt<300; attempt++)); do
        [[ ! -e $FIXTURE/readiness-paused ]] || break
        sleep .02
    done
    [[ -e $FIXTURE/readiness-paused && -e $LAB_RECEIPT && ! -e $LAB_PERMIT &&
        $(cat "$FIXTURE/events") == guard ]]
    kill -KILL "$controller"
    rc=0
    wait "$controller" 2>/dev/null || rc=$?
    [[ $rc == 137 ]]
    (
        exec 9<"$LITE_LOCK" 8<"$LITE_APPROVAL_LOCK"
        flock -x -n 9
        flock -x -n 8
        if [[ $withdrawal == yes ]]; then : > "$LITE_APPROVALS"; fi
    )
    touch "$FIXTURE/resume-readiness"
    for ((attempt=0; attempt<300; attempt++)); do
        [[ $(tail -n1 "$FIXTURE/events") != denied ]] || break
        sleep .02
    done
    [[ $(cat "$FIXTURE/events") == $'guard\ndenied' && ! -e $FIXTURE/java-started ]]
    grep -q '^pending ' "$LITE_RECORD"
    rm -- "$FIXTURE/pause-readiness"
    if [[ $withdrawal == yes ]]; then
        reject run_controller recover
        [[ ! -e $FIXTURE/java-started ]]
        (
            exec 8<"$LITE_APPROVAL_LOCK"
            flock -x -n 8
            cat "$FIXTURE/valid-approval" > "$LITE_APPROVALS"
        )
    fi
    (lite_run recover) >"$FIXTURE/recover-output" 2>&1 || { cat "$FIXTURE/recover-output" >&2; exit 1; }
    grep -q '^rolled-back ' "$LITE_RECORD"
    [[ -e $FIXTURE/java-started && ! -e $LAB_RECEIPT ]]
    printf 'PASS SIGKILL between guard and MySQL readiness blocks Java (withdrawal=%s)\n' "$withdrawal"
done

[[ $suite != --previous ]] || exit 0

# Feed both the simulated server and the approved TSV the expanded grants.
cp "$FIXTURE/db/mysql.grants.tsv" "$FIXTURE/strict-runtime-grants"
rm -f -- "$FIXTURE/jdbc-config-checked"
for table in lab_identity flyway_schema_history; do
    for privilege in INSERT UPDATE DELETE; do
        { cat "$FIXTURE/strict-runtime-grants"
          printf 'GRANT %s ON `ape_lite_lab13`.`%s` TO `labapp`@`localhost`\n' "$privilege" "$table"
        } > "$FIXTURE/db/observed-grants"
        sort "$FIXTURE/db/observed-grants" > "$FIXTURE/db/mysql.grants.tsv"
        reject bash "$FIXTURE/db-check" preflight
        reject bash "$FIXTURE/db-check" launch
        [[ ! -e $FIXTURE/jdbc-config-checked ]]
    done
done
cp "$FIXTURE/strict-runtime-grants" "$FIXTURE/db/observed-grants"
cat "$FIXTURE/strict-runtime-grants" > "$FIXTURE/db/mysql.grants.tsv"
printf 'lab_identity\n' >> "$FIXTURE/db/mysql.runtime-tables.txt"
reject bash "$FIXTURE/db-check" preflight
printf 'paper_catalog\nflyway_schema_history\n' > "$FIXTURE/db/mysql.runtime-tables.txt"
reject bash "$FIXTURE/db-check" preflight
printf 'paper_catalog\n' > "$FIXTURE/db/mysql.runtime-tables.txt"
bash "$FIXTURE/db-check" preflight
printf 'PASS runtime rejects INSERT UPDATE DELETE on both control tables even with matching grants TSV\n'

for release in A B; do
    for invalid in Vbad__incorrect.sql beforeInfo.sql afterValidate__unexpected.sql beforeMigrate.ps1; do
        file="$LAB_CONF/migrations/$release/$invalid"
        printf 'SELECT 1;\n' > "$file"
        chmod 0640 "$file"
        rm -f -- "$FIXTURE/flyway-called"
        reject bash "$FIXTURE/db-check" sql-manifest "$release"
        reject bash "$FIXTURE/db-check" history
        [[ ! -e $FIXTURE/flyway-called ]]
        rm -- "$file"
    done
    bash "$FIXTURE/db-check" sql-manifest "$release" | cmp - "$LAB_CONF/sql-$release.manifest"
done
bash "$FIXTURE/db-check" history > /dev/null
printf 'PASS both Flyway profiles reject malformed migration names and callbacks before CLI\n'

lite_read_state
lite_approval_locked true
for release in A B; do
    dir="$LAB_CONF/migrations/$release"
    manifest="$LAB_CONF/sql-$release.manifest"
    fixture="$dir/V1__fixture.sql"
    cp "$fixture" "$FIXTURE/fixture-sql-original"
    for mutation in edit remove add rename directory; do
        case $mutation in
            edit) printf 'SELECT 2;\n' >> "$fixture" ;;
            remove) rm -- "$fixture" ;;
            add) install -m 0640 "$fixture" "$dir/V2__added.sql" ;;
            rename) mv -- "$fixture" "$dir/V1__renamed.sql" ;;
            directory) mkdir -m 0750 "$dir/empty" ;;
        esac
        reject bash "$FIXTURE/db-check" history
        reject lite_approval_locked true
        case $mutation in
            edit|remove) install -m 0640 "$FIXTURE/fixture-sql-original" "$fixture" ;;
            add) rm -- "$dir/V2__added.sql" ;;
            rename) mv -- "$dir/V1__renamed.sql" "$fixture" ;;
            directory) rmdir -- "$dir/empty" ;;
        esac
        bash "$FIXTURE/db-check" sql-manifest "$release" | cmp - "$manifest"
    done
    cp "$manifest" "$FIXTURE/original.manifest"
    printf 'SELECT 2;\n' >> "$fixture"
    bash "$FIXTURE/db-check" sql-manifest "$release" > "$manifest"
    reject lite_approval_locked true
    cat "$FIXTURE/original.manifest" > "$manifest"
    install -m 0640 "$FIXTURE/fixture-sql-original" "$fixture"
    lite_approval_locked true
done
printf 'PASS both manifests detect content and inventory changes; replacement manifest cannot reuse approval\n'

printf 'LISTEN 0 128 127.0.0.1:13309 0.0.0.0:*\n' > "$FIXTURE/db/listeners"
bash "$FIXTURE/db-check" history > /dev/null
for listener in 0.0.0.0:13309 127.0.0.2:13309 127.0.0.1:13310; do
    printf 'LISTEN 0 128 %s 0.0.0.0:*\n' "$listener" > "$FIXTURE/db/listeners"
    rm -f -- "$FIXTURE/mysql-called"
    reject bash "$FIXTURE/db-check" history
    [[ ! -e $FIXTURE/mysql-called ]]
done
printf 'LISTEN 0 128 127.0.0.1:13309 0.0.0.0:*\nLISTEN 0 128 [::1]:13309 [::]:*\n' > "$FIXTURE/db/listeners"
reject bash "$FIXTURE/db-check" history
[[ ! -e $FIXTURE/mysql-called ]]
rm -- "$FIXTURE/db/listeners"
printf 'PASS Flyway audit requires exact IPv4 loopback and rejects wildcard IPv6 extras or wrong address or port\n'
