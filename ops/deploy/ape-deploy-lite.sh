#!/bin/bash
# A failed check at either side of && is meant to reject the input.
# shellcheck disable=SC2015
set -euo pipefail
export LC_ALL=C

# Share only the argument and JAR validation functions. Sourcing never invokes the executor.
# shellcheck source=ops/deploy/ape-deploy-lite-remote.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/ape-deploy-lite-remote.sh"

usage() {
    printf '%s\n' 'Usage: ape-deploy-lite.sh CANDIDATE.jar | status | recover'
}

remote() {
    local rc=0
    ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=10 \
        -o ClearAllForwardings=yes -o ServerAliveInterval=10 -o ServerAliveCountMax=3 ape-vps \
        sudo -n -- /usr/local/sbin/ape-deploy-lite-remote "$@" || rc=$?
    if (( rc == 255 )); then
        lite_error 'SSH failed; remote outcome unknown. Run status before attempting another deployment.'
    fi
    return "$rc"
}

[[ $# == 1 ]] || { usage >&2; exit 1; }
if [[ $1 == --help ]]; then usage; exit 0; fi
command -v ssh >/dev/null || lite_die 'ssh is required'

case $1 in
    status|recover) remote "$1" </dev/null ;;
    *)
        for tool in awk chmod dd mktemp rm rmdir sha256sum stat timeout unzip; do
            command -v "$tool" >/dev/null || lite_die "missing tool: $tool"
        done
        [[ -f $1 && ! -L $1 && -s $1 ]] || lite_die 'expected a non-empty regular JAR'
        size=$(stat -c %s -- "$1") && lite_size_format "$size" || lite_die 'JAR exceeds the size limit'
        umask 077
        snapshot=$(mktemp -d) || lite_die 'cannot allocate private snapshot'
        jar=$snapshot/candidate.jar
        trap 'rm -f -- "$jar"; rmdir -- "$snapshot"' EXIT
        trap 'exit 1' HUP INT TERM
        timeout -k 2 300 dd "if=$1" "of=$jar" bs=1M "count=$((size + 1))" \
            iflag=nofollow,nonblock,count_bytes status=none || lite_die 'cannot read input JAR'
        [[ $(stat -c %s -- "$jar") == "$size" ]] && chmod 0400 -- "$jar" ||
            lite_die 'input JAR changed size or snapshot could not be protected'
        version=$(lite_jar_version "$jar") && lite_version_format "$version" || lite_die 'invalid JAR manifest or structure'
        timeout 30 unzip -tqq "$jar" >/dev/null || lite_die 'invalid JAR archive'
        digest=$(lite_sha "$jar") && lite_sha_format "$digest" || lite_die 'cannot compute JAR SHA-256'
        remote deploy "$version" "$digest" "$size" < "$jar"
        ;;
esac
