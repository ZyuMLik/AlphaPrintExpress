#!/usr/bin/env python3
"""Create disposable MySQL schemas and exercise Papers preflight failures.

The caller supplies a 0600 admin defaults file for an already running local
MySQL 5.7.42. Every schema and user created here has a unique test prefix and
is removed in ``finally``. No existing schema is opened for mutation.
"""

import argparse
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parents[3]
PREFLIGHT = ROOT / "src/test/mysql/papers_preflight.py"
FIXTURE = ROOT / "src/test/resources/mysql-it/papers-full-ape-legacy.sql"


def run(command, *, input_text=None, cwd=ROOT, check=True):
    result = subprocess.run(command, input=input_text, text=True, cwd=cwd,
                            capture_output=True, timeout=180)
    if check and result.returncode:
        raise AssertionError(result.stdout + result.stderr)
    return result


def mysql(args, schema, statement=None, input_file=None, check=True):
    command = [str(args.mysql), f"--defaults-file={args.defaults_file}", "--protocol=tcp",
               "--host=127.0.0.1", f"--port={args.port}", "--batch", "--raw",
               "--skip-column-names", "--default-character-set=utf8mb4"]
    if schema:
        command.append(schema)
    if input_file:
        with input_file.open("rb") as stream:
            return subprocess.run(command, stdin=stream, cwd=ROOT, capture_output=True,
                                  timeout=60, check=check)
    return run(command, input_text=statement, check=check)


def preflight(args, schema, *, migrated, defaults_file, flyway_user=None, expected_uuid=None,
              expected_port=None, expected_datadir=None):
    command = [sys.executable, str(PREFLIGHT), f"--defaults-file={defaults_file}",
               f"--schema={schema}", f"--port={args.port}",
               f"--expected-server-port={expected_port or args.expected_server_port}",
               f"--expected-server-uuid={expected_uuid or args.expected_uuid}",
               f"--expected-datadir={expected_datadir or args.expected_datadir}"]
    if flyway_user:
        command.append(f"--expected-flyway-user={flyway_user}")
    if migrated:
        command.append("--require-migrations")
    return run(command, check=False)


def flyway(args, config, goal):
    return run([str(args.maven), "-o", "-B", "-ntp",
                f"-Dmaven.repo.local={args.maven_repository}",
                f"-Dflyway.configFiles={config}", "-Ppapers-schema-migrations",
                f"flyway:{goal}"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--defaults-file", type=Path, required=True)
    parser.add_argument("--mysql", type=Path, default=Path("/usr/bin/mysql"))
    parser.add_argument("--mysqldump", type=Path, default=Path("/usr/bin/mysqldump"))
    parser.add_argument("--maven", type=Path, default=ROOT / "mvnw")
    parser.add_argument("--maven-repository", type=Path, default=Path.home() / ".m2/repository")
    parser.add_argument("--fixture", type=Path, default=FIXTURE)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--expected-server-port", type=int, required=True)
    parser.add_argument("--expected-uuid", required=True)
    parser.add_argument("--expected-datadir", type=Path, required=True)
    args = parser.parse_args()
    if not args.defaults_file.is_file() or args.defaults_file.stat().st_mode & 0o077:
        raise SystemExit("admin defaults file must exist with mode 0600")
    run_id = secrets.token_hex(5)
    base = f"ape_preflight_test_{run_id}"
    schemas = [base]
    migrator = f"preflight_migrator_{run_id}"
    password = secrets.token_urlsafe(24)
    temp = Path(tempfile.mkdtemp(prefix="ape-preflight-contract-"))
    config = temp / "flyway.conf"
    try:
        mysql(args, None, f"CREATE DATABASE {base} CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;\n"
                         f"CREATE USER '{migrator}'@'%' IDENTIFIED BY '{password}';\n"
                         f"GRANT ALL ON {base}.* TO '{migrator}'@'%';")
        mysql(args, base, input_file=args.fixture)
        before = preflight(args, base, migrated=False, defaults_file=args.defaults_file)
        assert before.returncode == 0, before.stderr
        config.write_text(f"flyway.url=jdbc:mysql://127.0.0.1:{args.port}/{base}?sslMode=DISABLED&allowPublicKeyRetrieval=true\n"
                          f"flyway.user={migrator}\nflyway.password={password}\n")
        config.chmod(0o600)
        flyway(args, config, "baseline")
        flyway(args, config, "migrate")
        flyway(args, config, "validate")
        after = preflight(args, base, migrated=True, defaults_file=args.defaults_file,
                          flyway_user=migrator)
        assert after.returncode == 0, after.stderr

        dump = temp / "correct.sql"
        with dump.open("wb") as output:
            result = subprocess.run([str(args.mysqldump), f"--defaults-file={args.defaults_file}",
                                     "--protocol=tcp", "--host=127.0.0.1", f"--port={args.port}",
                                     "--single-transaction", "--no-tablespaces", base],
                                    stdout=output, stderr=subprocess.PIPE, timeout=60)
        assert result.returncode == 0, result.stderr.decode()

        damages = {
            "missing_receipt_index": "ALTER TABLE paper_write_requests DROP INDEX idx_paper_write_requests_paper;",
            "narrow_log_column": "ALTER TABLE paper_logs MODIFY paper_old VARCHAR(255) NULL;",
            "checksum_drift": "UPDATE ape_papers_schema_history SET checksum=12345 WHERE version='3';",
            "unexpected_table": "CREATE TABLE unexpected_preflight_table (id INT PRIMARY KEY) ENGINE=InnoDB;",
            "wrong_collation": "ALTER TABLE papers CONVERT TO CHARACTER SET latin1 COLLATE latin1_swedish_ci;",
        }
        for label, damage in damages.items():
            schema = f"{base}_{label}"
            schemas.append(schema)
            mysql(args, None, f"CREATE DATABASE {schema} CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;")
            mysql(args, schema, input_file=dump)
            mysql(args, schema, damage)
            failed = preflight(args, schema, migrated=True, defaults_file=args.defaults_file,
                               flyway_user=migrator)
            assert failed.returncode != 0, f"preflight accepted damaged schema {label}"
            if label == "checksum_drift":
                unchanged = mysql(args, schema, "SELECT checksum FROM ape_papers_schema_history WHERE version='3';")
                assert unchanged.stdout.strip() == "12345", failed.stderr
        wrong_identity = preflight(args, base, migrated=True, defaults_file=args.defaults_file,
                                   flyway_user=migrator, expected_uuid="00000000-0000-0000-0000-000000000000")
        assert wrong_identity.returncode != 0, "preflight accepted a wrong server UUID"
        wrong_port = preflight(args, base, migrated=True, defaults_file=args.defaults_file,
                               flyway_user=migrator, expected_port=args.expected_server_port + 1)
        assert wrong_port.returncode != 0, "preflight accepted a wrong server port"
        wrong_datadir = preflight(args, base, migrated=True, defaults_file=args.defaults_file,
                                  flyway_user=migrator, expected_datadir="/tmp/not-this-datadir")
        assert wrong_datadir.returncode != 0, "preflight accepted a wrong datadir"
        print(f"PASS: correct schema plus {len(damages)} DDL/history defects rejected without repair")
    finally:
        drop = "\n".join(f"DROP DATABASE IF EXISTS {schema};" for schema in schemas)
        drop += f"\nDROP USER IF EXISTS '{migrator}'@'%';"
        mysql(args, None, drop, check=False)
        for child in temp.iterdir():
            child.unlink()
        temp.rmdir()


if __name__ == "__main__":
    main()
