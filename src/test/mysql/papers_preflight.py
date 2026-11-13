#!/usr/bin/env python3
"""Read-only identity and schema preflight for an isolated Papers database.

The script refuses to use a Unix socket or an implicit client configuration. It
requires a loopback TCP port, an expected datadir, and the exact server version.
It never sends a mutating SQL statement.
"""

import argparse
import json
from pathlib import Path
import subprocess
import sys


BASE_TABLES = {"papers", "paper_logs", "offices"}
MIGRATED_TABLES = BASE_TABLES | {"paper_write_requests", "ape_papers_schema_history"}


def mysql(args, sql):
    command = [
        str(args.mysql),
        f"--defaults-file={args.defaults_file}",
        "--protocol=tcp",
        "--host=127.0.0.1",
        f"--port={args.port}",
        "--batch",
        "--raw",
        "--skip-column-names",
        "--default-character-set=utf8mb4",
        args.schema,
    ]
    result = subprocess.run(command, input=sql, text=True, capture_output=True, timeout=20)
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or "mysql read-only query failed")
    return result.stdout.rstrip("\n")


def one_row(args, sql):
    rows = mysql(args, sql).splitlines()
    if len(rows) != 1:
        raise RuntimeError(f"Expected one row, got {len(rows)}")
    return rows[0].split("\t")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysql", type=Path, default=Path("/usr/bin/mysql"))
    parser.add_argument("--defaults-file", type=Path, required=True)
    parser.add_argument("--schema", required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--expected-server-port", type=int)
    parser.add_argument("--expected-version", default="5.7.42")
    parser.add_argument("--expected-datadir", type=Path, required=True)
    parser.add_argument("--expected-server-uuid")
    parser.add_argument("--require-migrations", action="store_true")
    args = parser.parse_args()

    require(args.port > 0, "port must be positive")
    require(args.port != 8088, "the application port is not a MySQL test port")
    require(args.schema.startswith("ape_"), "refusing a non-laboratory schema name")
    require(args.defaults_file.is_file(), "defaults file is missing")
    require(args.defaults_file.stat().st_mode & 0o077 == 0, "defaults file must be mode 0600")
    require(args.mysql.is_file(), "mysql client is missing")

    identity = one_row(args, """
        SELECT DATABASE(), VERSION(), @@version_comment, @@server_uuid, @@hostname,
               @@port, @@datadir, @@default_storage_engine, @@character_set_server,
               @@collation_server, @@sql_mode, @@time_zone, @@lower_case_table_names;
    """)
    (database, version, version_comment, server_uuid, hostname, port, datadir,
     engine, charset, collation, sql_mode, time_zone, lower_case) = identity
    require(database == args.schema, "connected schema differs from requested schema")
    require(version.split("-", 1)[0] == args.expected_version,
            f"expected MySQL {args.expected_version}, got {version}")
    expected_server_port = args.expected_server_port or args.port
    require(int(port) == expected_server_port, "server port differs from requested port")
    require(Path(datadir).resolve() == args.expected_datadir.resolve(), "unexpected MySQL datadir")
    if args.expected_server_uuid:
        require(server_uuid == args.expected_server_uuid, "unexpected MySQL server UUID")
    require(engine == "InnoDB", "default storage engine is not InnoDB")

    tables = set(mysql(args, "SHOW TABLES;").splitlines())
    required_tables = MIGRATED_TABLES if args.require_migrations else BASE_TABLES
    require(required_tables <= tables, "required tables are missing")
    if not args.require_migrations:
        require(not (tables & {"paper_write_requests", "ape_papers_schema_history"}),
                "migration tables already exist before migration")

    engines = mysql(args, """
        SELECT table_name, engine FROM information_schema.tables
        WHERE table_schema = DATABASE()
          AND table_name IN ('papers', 'paper_logs', 'offices',
                             'paper_write_requests', 'ape_papers_schema_history')
        ORDER BY table_name;
    """).splitlines()
    for line in engines:
        table, table_engine = line.split("\t")
        require(table_engine == "InnoDB", f"{table} is not InnoDB")

    columns = mysql(args, """
        SELECT table_name, column_name, data_type, is_nullable, column_default
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND ((table_name = 'papers' AND column_name = 'version')
            OR (table_name = 'paper_logs' AND column_name IN ('paper_old', 'paper_update', 'paper_correction')))
        ORDER BY table_name, column_name;
    """).splitlines()
    column_map = {tuple(line.split("\t")) for line in columns}
    if args.require_migrations:
        require(("papers", "version", "bigint", "NO", "0") in column_map,
                "papers.version does not have the migrated definition")
        for name in ("paper_old", "paper_update", "paper_correction"):
            require(("paper_logs", name, "text", "YES", "NULL") in column_map,
                    f"paper_logs.{name} is not TEXT NULL")
    else:
        require(not any(row[0] == "papers" and row[1] == "version" for row in column_map),
                "papers.version already exists before migration")

    history = []
    if "ape_papers_schema_history" in tables:
        history = mysql(args, """
            SELECT version, checksum, success, installed_rank
            FROM ape_papers_schema_history ORDER BY installed_rank;
        """).splitlines()
        require(all(row.split("\t")[2] == "1" for row in history), "Flyway has a failed migration")
    if args.require_migrations:
        versions = [row.split("\t")[0] for row in history if row.split("\t")[0] != "0"]
        require(versions == ["1", "2", "3"], f"unexpected Flyway versions: {versions}")

    print(json.dumps({
        "schema": database,
        "version": version,
        "versionComment": version_comment,
        "serverUuid": server_uuid,
        "hostname": hostname,
        "clientPort": args.port,
        "serverPort": int(port),
        "datadir": str(Path(datadir).resolve()),
        "engine": engine,
        "charset": charset,
        "collation": collation,
        "sqlMode": sql_mode,
        "timeZone": time_zone,
        "lowerCaseTableNames": lower_case,
        "tables": sorted(tables),
        "flywayHistoryRows": len(history),
        "migrationsRequired": args.require_migrations,
    }, ensure_ascii=False, sort_keys=True))


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, subprocess.SubprocessError) as error:
        print(f"PREFLIGHT FAILED: {error}", file=sys.stderr)
        raise SystemExit(1)
