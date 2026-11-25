# shellcheck shell=bash
# Shared by the generated controller and the database-audit helper.

sql_audit_gid() { getent group ape-lab13-audit | cut -d: -f3; }

sql_manifest() {
    python3 - "$@" <<'PY'
import hashlib
import os
import re
import stat
import sys

conf, release, owner, group, action = sys.argv[1:6]
pin = sys.argv[6] if len(sys.argv) == 7 else None
owner, group = int(owner), int(group)
migration = re.compile(r"(?:V[0-9]+(?:[._][0-9]+)*|R)__[A-Za-z0-9][A-Za-z0-9_ .-]*\.sql")
directory = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.-]*")

def metadata(path, kind, mode):
    info = os.lstat(path)
    if (not kind(info.st_mode) or stat.S_IMODE(info.st_mode) != mode
            or info.st_uid != owner or info.st_gid != group):
        raise ValueError("unsafe SQL tree or manifest metadata")

def digest_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as source:
        for chunk in iter(lambda: source.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()

def scan(path, prefix):
    rows = []
    count = 0
    with os.scandir(path) as entries:
        for entry in entries:
            relative = prefix + entry.name
            if entry.is_dir(follow_symlinks=False):
                if not directory.fullmatch(entry.name):
                    raise ValueError("unexpected migration directory name")
                metadata(entry.path, stat.S_ISDIR, 0o750)
                rows.append((relative, "D " + relative))
                children, files = scan(entry.path, relative + "/")
                rows.extend(children)
                count += files
            else:
                if not migration.fullmatch(entry.name):
                    raise ValueError("unexpected migration or callback name")
                metadata(entry.path, stat.S_ISREG, 0o640)
                rows.append((relative, "F " + digest_file(entry.path) + "  " + relative))
                count += 1
    return rows, count

try:
    if release not in ("A", "B") or action not in ("show", "verify"):
        raise ValueError("invalid manifest request")
    migrations = os.path.join(conf, "migrations")
    root = os.path.join(migrations, release)
    metadata(migrations, stat.S_ISDIR, 0o750)
    metadata(root, stat.S_ISDIR, 0o750)
    rows, count = scan(root, "")
    if not count:
        raise ValueError("empty SQL tree")
    actual = ("sql-manifest-v1\n" + "\n".join(row for _, row in sorted(rows)) + "\n").encode("ascii")
    if action == "show":
        sys.stdout.buffer.write(actual)
    else:
        path = os.path.join(conf, "sql-" + release + ".manifest")
        metadata(path, stat.S_ISREG, 0o640)
        with open(path, "rb") as source:
            expected = source.read(len(actual) + 1)
        if expected != actual or (pin is not None and hashlib.sha256(expected).hexdigest() != pin):
            raise ValueError("SQL manifest mismatch")
except (OSError, ValueError) as error:
    print("APE lab: " + str(error), file=sys.stderr)
    sys.exit(1)
PY
}
