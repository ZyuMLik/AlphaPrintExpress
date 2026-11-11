"""Run the Papers Flyway profile against a newly initialized local MySQL 5.7 or 8."""

import argparse
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import tempfile
import time


ROOT = Path(__file__).resolve().parents[3]
SCHEMA = "ape_papers_migration_test"
HISTORY = "ape_papers_schema_history"

LEGACY_SCHEMA = ROOT / "src/test/resources/mysql-it/papers-legacy.sql"


def run_tests(args, work, server_env):
    root_password = secrets.token_hex(24)
    migration_password = secrets.token_hex(24)
    data = work / "data"
    sock = work / "mysql.sock"
    init_sql = work / "init.sql"
    init_sql.write_text(f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{root_password}';\n")
    init_sql.chmod(0o600)
    client_config = work / "mysql.cnf"
    client_config.write_text(f"[client]\nuser=root\npassword={root_password}\nsocket={sock}\n")
    client_config.chmod(0o600)
    with socket.socket() as port_probe:
        port_probe.bind(("127.0.0.1", 0))
        port = port_probe.getsockname()[1]

    server_command = [str(args.mysqld), "--no-defaults", f"--datadir={data}",
                      "--innodb-buffer-pool-size=32M"]
    for path, option in ((args.basedir, "basedir"), (args.messages_dir, "lc-messages-dir"),
                         (args.plugin_dir, "plugin-dir")):
        if path:
            server_command.append(f"--{option}={path}")
    subprocess.run(server_command + ["--initialize-insecure", f"--log-error={work / 'initialize.log'}"],
                   cwd=work, env=server_env, check=True, timeout=60, capture_output=True)
    uuid = re.search(r"(?m)^server-uuid=(\S+)", (data / "auto.cnf").read_text()).group(1)
    (work / "mysql-started").touch()
    server = subprocess.Popen(server_command + [
        f"--socket={sock}", f"--port={port}", f"--pid-file={work / 'mysql.pid'}",
        f"--log-error={work / 'server.log'}", f"--init-file={init_sql}",
        "--bind-address=127.0.0.1", "--loose-mysqlx=OFF", "--skip-log-bin",
        "--max-connections=12", "--table-open-cache=64", "--performance-schema=OFF",
        "--default-storage-engine=InnoDB",
    ], cwd=work, env=server_env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def sql(statement, *, schema=None, error=None):
        command = [str(args.mysql), f"--defaults-file={client_config}", "--protocol=SOCKET",
                   "--batch", "--raw", "--skip-column-names", "--default-character-set=utf8mb4"]
        if schema:
            command.append(schema)
        result = subprocess.run(command, input=statement, text=True, capture_output=True,
                                env=server_env, cwd=work, timeout=20)
        if error:
            assert result.returncode and error in result.stderr, result.stderr
        else:
            result.check_returncode()
        return result.stdout.rstrip("\n")

    verified = False
    try:
        for _ in range(120):
            if server.poll() is not None:
                raise RuntimeError("Private MySQL stopped before accepting connections")
            try:
                identity = sql("SELECT @@server_uuid, @@datadir, @@default_storage_engine, @@port, VERSION();").split("\t")
            except subprocess.CalledProcessError:
                time.sleep(0.2)
            else:
                if identity[:4] != [uuid, str(data) + "/", "InnoDB", str(port)]:
                    raise RuntimeError("Unexpected database identity")
                verified = True
                print(f"MySQL {identity[4]} on a private datadir", flush=True)
                break
        else:
            raise RuntimeError("Private MySQL startup timed out")
        init_sql.unlink()
        sql(f"""CREATE DATABASE {SCHEMA} CHARACTER SET utf8mb4;
                CREATE USER 'papers_migrator'@'127.0.0.1' IDENTIFIED BY '{migration_password}';
                GRANT ALL ON {SCHEMA}.* TO 'papers_migrator'@'127.0.0.1';""")
        sql(LEGACY_SCHEMA.read_text(), schema=SCHEMA)
        project = work / "project"
        shutil.copytree(ROOT / "db/migrations/papers", project / "db/migrations/papers")
        shutil.copyfile(ROOT / "pom.xml", project / "pom.xml")
        settings = work / "settings.xml"
        settings.write_text("<settings/>\n")
        flyway = work / "flyway.conf"
        flyway.write_text(
            f"flyway.url=jdbc:mysql://127.0.0.1:{port}/{SCHEMA}?sslMode=DISABLED&allowPublicKeyRetrieval=true\n"
            f"flyway.user=papers_migrator\nflyway.password={migration_password}\n")
        flyway.chmod(0o600)
        maven_env = {"PATH": os.defpath, "HOME": str(work), "LANG": "C.UTF-8",
                     "MAVEN_SKIP_RC": "1", "MAVEN_OPTS": "-Xmx192m"}
        command = [str(args.maven), "-B", "-ntp", "-s", str(settings), "-gs", str(settings),
                   f"-Dmaven.repo.local={args.maven_repository}", f"-Dflyway.configFiles={flyway}",
                   "-Ppapers-schema-migrations"]
        if args.offline:
            command.append("-o")

        def migrate(goal, expected_error=None, *, target=None):
            goal_args = [f"-Dflyway.target={target}"] if target is not None else []
            result = subprocess.run(command + goal_args + [f"flyway:{goal}"], cwd=project, env=maven_env,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=180)
            if expected_error:
                assert result.returncode and expected_error.lower() in result.stdout.lower(), result.stdout
            else:
                assert not result.returncode, result.stdout

        def check(statement, **kwargs):
            try:
                return sql(statement, schema=SCHEMA, **kwargs)
            except subprocess.CalledProcessError as error:
                raise AssertionError(error.stderr) from error

        check_migrations(check, migrate, project)
    finally:
        try:
            if verified and server.poll() is None:
                if sql("SELECT @@server_uuid;") != uuid:
                    raise RuntimeError("Refusing to stop an unrelated MySQL")
                sql("SHUTDOWN;")
        finally:
            if server.poll() is None:
                try:
                    server.wait(timeout=12)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait(timeout=5)
            if server.poll() is not None:
                (work / "mysql-stopped").touch()


def check_migrations(sql, migrate, project):
    sql("""
        INSERT INTO paper_logs (id, paper_old, paper_update, paper_correction, office_id)
        VALUES (40, CONCAT(REPEAT(CONVERT(0xD0B6 USING utf8mb4), 254), ' '),
                NULL, REPEAT(CONVERT(0xD18F USING utf8mb4), 255), 1);
        """)
    assert sql("""
        SELECT CHAR_LENGTH(paper_old), OCTET_LENGTH(paper_old) FROM paper_logs WHERE id=40;
        """) == "255\t509"
    snapshot = """
        SELECT id, cell, name, density, width, height, sheets, date_of_changes, office_id FROM papers ORDER BY id;
        SELECT * FROM offices ORDER BY id;
        SELECT id, date_correction, HEX(paper_old), HEX(paper_update), HEX(paper_correction), office_id
        FROM paper_logs ORDER BY id;
        """
    original = sql(snapshot)
    history = f"SELECT version, checksum, success FROM {HISTORY} ORDER BY installed_rank;"
    migrate("migrate", "non-empty schema")
    migrate("baseline")
    migrate("migrate", target=2)
    prior_history = sql(history)
    assert re.fullmatch(r"0\tNULL\t1\n1\t-?\d+\t1\n2\t-?\d+\t1", prior_history), prior_history
    migrate("migrate")
    migrate("validate")
    assert sql(snapshot) == original, "Existing rows changed during migration"
    assert sql("SELECT GROUP_CONCAT(version ORDER BY id) FROM papers;") == "0,0,0"
    assert sql("""
        SELECT data_type, is_nullable, column_default FROM information_schema.columns
        WHERE table_schema=DATABASE() AND table_name='papers' AND column_name='version';
        """) == "bigint\tNO\t0"
    assert sql("""
        SELECT column_name, data_type, is_nullable FROM information_schema.columns
        WHERE table_schema=DATABASE() AND table_name='paper_logs'
          AND column_name IN ('paper_old', 'paper_update', 'paper_correction')
        ORDER BY column_name;
        """) == "paper_correction\ttext\tYES\npaper_old\ttext\tYES\npaper_update\ttext\tYES"
    applied = sql(history)
    assert re.fullmatch(re.escape(prior_history) + r"\n3\t-?\d+\t1", applied), applied
    print("PASS: explicit baseline, V1/V2/V3, byte-for-byte history and version default preserved", flush=True)

    sql("""INSERT INTO papers (id, cell, name, density, width, height, sheets, office_id)
           VALUES (22, 'B-2', 'Legacy create', 120, 320, 450, 20, 2);
           UPDATE papers SET sheets=19, office_id=1 WHERE id=22;
           INSERT INTO paper_logs (id, paper_old, paper_update, office_id) VALUES (42, '20', '19', 1);""")
    assert sql("SELECT version, sheets, office_id FROM papers WHERE id=22;") == "0\t19\t1"
    assert sql("""
        SELECT engine FROM information_schema.tables
        WHERE table_schema=DATABASE() AND table_name='paper_write_requests';
        """) == "InnoDB"
    key = "X'0a6f97032d5f40e9874ef287830b73dc'"
    reserve = ("INSERT INTO paper_write_requests "
               "(actor_id, operation_key, operation_kind, request_format, request_hash, created_at) "
               f"VALUES (7, {key}, 'UPDATE', 1, UNHEX(SHA2('command', 256)), UTC_TIMESTAMP(6));")
    sql(f"""START TRANSACTION;
            {reserve}
            UPDATE papers SET sheets=sheets+1 WHERE id=22;
            INSERT INTO paper_logs (id, paper_old, paper_update) VALUES (43, '19', '20');
            ROLLBACK;""")
    assert sql("SELECT COUNT(*) FROM paper_write_requests; SELECT sheets FROM papers WHERE id=22;"
               "SELECT COUNT(*) FROM paper_logs WHERE id=43;") == "0\n19\n0"
    sql(f"""START TRANSACTION;
            {reserve}
            UPDATE papers SET sheets=sheets+1 WHERE id=22;
            INSERT INTO paper_logs (id, paper_old, paper_update) VALUES (43, '19', '20');
            UPDATE paper_write_requests SET paper_id=22, journal_id=43, response_status=200,
                response_type='application/json', response_body=X'7B22736865657473223A32307D',
                completed_at=UTC_TIMESTAMP(6) WHERE actor_id=7 AND operation_key={key};
            COMMIT;""")
    sql(reserve.replace("'command'", "'different command'"), error="ERROR 1062")
    other_actor = reserve.replace("VALUES (7,", "VALUES (8,").replace("'command'", "'another actor'")
    sql(f"START TRANSACTION; {other_actor} ROLLBACK;")
    assert sql("""SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index)
                  FROM information_schema.statistics WHERE table_schema=DATABASE()
                  AND table_name='paper_write_requests' AND index_name='PRIMARY';""") == "actor_id,operation_key"
    assert sql("""SELECT column_name FROM information_schema.statistics WHERE table_schema=DATABASE()
                  AND table_name='paper_write_requests' AND index_name='idx_paper_write_requests_paper';""") == "paper_id"
    assert sql("SELECT sheets FROM papers WHERE id=22;") == "20"
    sql("DELETE FROM paper_logs WHERE id=43; DELETE FROM papers WHERE id=22;")
    receipt = "SELECT paper_id,journal_id,response_status,HEX(response_body) FROM paper_write_requests WHERE actor_id=7;"
    assert sql(receipt) == "22\t43\t200\t7B22736865657473223A32307D"
    print("PASS: legacy writes, unique operation key, atomic rollback and durable result", flush=True)

    migrate("migrate")
    assert sql(history) == applied and sql(receipt).endswith("7B22736865657473223A32307D")
    migrate("clean", "disabled")
    migration = project / "db/migrations/papers/V3__widen_paper_log_text.sql"
    migration.write_text(migration.read_text() + "\n-- Deliberate checksum drift in the disposable copy.\n")
    migrate("validate", "checksum mismatch")
    migrate("migrate", "checksum mismatch")
    assert sql(history) == applied
    print("PASS: no-op rerun, clean disabled and checksum drift rejected", flush=True)


def main():
    if not __debug__:
        raise SystemExit("Run the migration tests with Python assertions enabled")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysqld", type=Path, default=Path("/usr/sbin/mysqld"))
    parser.add_argument("--mysql", type=Path, default=Path("/usr/bin/mysql"))
    parser.add_argument("--maven", required=True, type=Path)
    parser.add_argument("--maven-repository", type=Path, default=Path.home() / ".m2/repository")
    parser.add_argument("--basedir", type=Path)
    parser.add_argument("--messages-dir", type=Path)
    parser.add_argument("--plugin-dir", type=Path)
    parser.add_argument("--library-dir", type=Path)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    work = Path(tempfile.mkdtemp(prefix="ape-papers-migration-"))
    server_env = {"PATH": os.defpath, "HOME": str(work), "LANG": "C.UTF-8",
                  "MYSQL_TEST_LOGIN_FILE": str(work / "empty-login-file")}
    if args.library_dir:
        server_env["LD_LIBRARY_PATH"] = str(args.library_dir)
    try:
        run_tests(args, work, server_env)
    finally:
        if (work / "mysql-stopped").exists() or not (work / "mysql-started").exists():
            shutil.rmtree(work)
        else:
            print(f"Temporary MySQL cleanup failed in {work}", flush=True)


if __name__ == "__main__":
    main()
