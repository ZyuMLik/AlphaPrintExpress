#!/usr/bin/env python3
"""Read-only identity and DDL preflight for an isolated Papers database.

The default ``full`` contract describes every table required by the complete
AlphaPrintExpress JPA model and the Papers V1-V3 migrations. The optional
``papers-minimal`` contract is retained for the small migration-only fixture.
The script never sends a mutating SQL statement.
"""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys


FULL_BASE_TABLES = {
    "offices", "papers", "paper_logs", "users", "paper_prices",
    "prices_for_envelopes", "price_of_printing", "price_of_lamination",
    "price_of_lamination_agency", "post_printing_processing", "plotter_circles",
}
MINIMAL_BASE_TABLES = {"papers", "paper_logs", "offices"}
MIGRATION_TABLES = {"paper_write_requests", "ape_papers_schema_history"}
TABLE_COLLATION = "utf8mb4_unicode_ci"
EXPECTED_FLYWAY_CHECKSUMS = {"1": "-81150517", "2": "-309444447", "3": "-27518005"}


def column(column_type, nullable, default=None, extra="", collation=None):
    return {"type": column_type, "nullable": "YES" if nullable else "NO",
            "default": default, "extra": extra, "collation": collation}


def int_columns(names):
    return {name: column("int(11)", False) for name in names}


def identity_columns():
    return {"id": column("int(11)", False, extra="auto_increment")}


def price_columns():
    return {"id": column("int(11)", False, extra="auto_increment"),
            "name": column("varchar(255)", False, collation=TABLE_COLLATION)}


def full_base_columns():
    papers = identity_columns() | {
        "cell": column("varchar(255)", False, collation=TABLE_COLLATION),
        "name": column("varchar(255)", False, collation=TABLE_COLLATION),
        **int_columns(("density", "width", "height", "sheets")),
        "date_of_changes": column("datetime(6)", True),
        "office_id": column("int(11)", True),
    }
    paper_logs = {
        "id": column("bigint(20)", False, extra="auto_increment"),
        "date_correction": column("datetime(6)", True),
        "paper_old": column("varchar(255)", True, collation=TABLE_COLLATION),
        "paper_update": column("varchar(255)", True, collation=TABLE_COLLATION),
        "paper_correction": column("varchar(255)", True, collation=TABLE_COLLATION),
        "office_id": column("int(11)", True),
    }
    offices = {"id": column("int(11)", False),
               "office": column("varchar(255)", True, collation=TABLE_COLLATION)}
    users = {
        "id": column("int(11)", False, extra="auto_increment"),
        "name": column("varchar(255)", False, collation=TABLE_COLLATION),
        "password": column("varchar(255)", False, collation=TABLE_COLLATION),
        "roles": column("varchar(255)", True, collation=TABLE_COLLATION),
    }
    paper_prices = price_columns() | {
        "density": column("int(11)", False),
        "format": column("varchar(255)", False, collation=TABLE_COLLATION),
        "price": column("int(11)", False), "price_agency": column("int(11)", False),
    }
    envelopes = price_columns() | {
        "density": column("int(11)", False),
        "format": column("varchar(255)", False, collation=TABLE_COLLATION),
        "price": column("int(11)", False),
    }
    printing = {"id": column("int(11)", False, extra="auto_increment"),
                "chroma": column("varchar(255)", False, collation=TABLE_COLLATION),
                **int_columns(("circulation_up_to1", "circulation_up_to5", "circulation_up_to10",
                               "circulation_up_to20", "circulation_up_to30", "circulation_up_to50",
                               "circulation_up_to100", "circulation_up_to200", "circulation_up_to300",
                               "circulation_up_to500", "circulation_up_to1000"))}
    lamination = price_columns() | {
        "microns": column("int(11)", False),
        **int_columns(("circulation_up_to1", "circulation_up_to10", "circulation_up_to25",
                       "circulation_up_to50", "circulation_up_to100", "circulation_up_to250",
                       "circulation_up_to500"))}
    post_printing = {"id": column("int(11)", False, extra="auto_increment"),
                     "name": column("varchar(255)", False, collation=TABLE_COLLATION),
                     "service_type": column("varchar(255)", False, collation=TABLE_COLLATION),
                     "price": column("double", False)}
    plotter = {"id": column("int(11)", False, extra="auto_increment"),
               "diameter": column("int(11)", False),
               **int_columns(("self_adhesive_paper_320x450_to_substrate",
                              "self_adhesive_paper_324x470_to_substrate",
                              "self_adhesive_paper_324x487_to_substrate",
                              "self_adhesive_upm_320x450_to_substrate",
                              "paper_320x450", "paper_324x470", "paper_324x487"))}
    return {"offices": offices, "papers": papers, "paper_logs": paper_logs, "users": users,
            "paper_prices": paper_prices, "prices_for_envelopes": envelopes,
            "price_of_printing": printing, "price_of_lamination": lamination,
            "price_of_lamination_agency": lamination.copy(),
            "post_printing_processing": post_printing, "plotter_circles": plotter}


def minimal_columns():
    return {
        "offices": {"id": column("int(11)", False),
                    "office": column("varchar(255)", True, collation=TABLE_COLLATION)},
        "papers": {
            "id": column("int(11)", False, extra="auto_increment"),
            "cell": column("varchar(255)", True, collation=TABLE_COLLATION),
            "name": column("varchar(255)", True, collation=TABLE_COLLATION),
            "density": column("int(11)", True), "width": column("int(11)", True),
            "height": column("int(11)", True), "sheets": column("int(11)", True),
            "date_of_changes": column("datetime(6)", True), "office_id": column("int(11)", True),
        },
        "paper_logs": {
            "id": column("bigint(20)", False, extra="auto_increment"),
            "date_correction": column("datetime(6)", True),
            "paper_old": column("varchar(255)", True, collation=TABLE_COLLATION),
            "paper_update": column("varchar(255)", True, collation=TABLE_COLLATION),
            "paper_correction": column("varchar(255)", True, collation=TABLE_COLLATION),
            "office_id": column("int(11)", True),
        },
    }


def migrated_columns(contract):
    columns = full_base_columns() if contract == "full" else minimal_columns()
    columns = {table: dict(values) for table, values in columns.items()}
    columns["papers"]["version"] = column("bigint(20)", False, "0")
    for name in ("paper_old", "paper_update", "paper_correction"):
        columns["paper_logs"][name] = column("text", True, collation=TABLE_COLLATION)
    columns["paper_write_requests"] = {
        "actor_id": column("int(11)", False), "operation_key": column("binary(16)", False),
        "operation_kind": column("varchar(16)", False, collation="ascii_bin"),
        "request_format": column("smallint(5) unsigned", False), "request_hash": column("binary(32)", False),
        "paper_id": column("int(11)", True), "journal_id": column("bigint(20)", True),
        "response_status": column("smallint(5) unsigned", True),
        "response_type": column("varchar(100)", True, collation=TABLE_COLLATION),
        "response_location": column("varchar(512)", True, collation=TABLE_COLLATION),
        "response_body": column("blob", True), "created_at": column("datetime(6)", False),
        "completed_at": column("datetime(6)", True),
    }
    columns["ape_papers_schema_history"] = {
        "installed_rank": column("int(11)", False), "version": column("varchar(50)", True, collation=TABLE_COLLATION),
        "description": column("varchar(200)", False, collation=TABLE_COLLATION),
        "type": column("varchar(20)", False, collation=TABLE_COLLATION),
        "script": column("varchar(1000)", False, collation=TABLE_COLLATION),
        "checksum": column("int(11)", True), "installed_by": column("varchar(100)", False, collation=TABLE_COLLATION),
        "installed_on": column("timestamp", False, "CURRENT_TIMESTAMP"),
        "execution_time": column("int(11)", False), "success": column("tinyint(1)", False),
    }
    return columns


PRIMARY_KEYS = {
    "offices": ("id",), "papers": ("id",), "paper_logs": ("id",), "users": ("id",),
    "paper_prices": ("id",), "prices_for_envelopes": ("id",), "price_of_printing": ("id",),
    "price_of_lamination": ("id",), "price_of_lamination_agency": ("id",),
    "post_printing_processing": ("id",), "plotter_circles": ("id",),
    "paper_write_requests": ("actor_id", "operation_key"), "ape_papers_schema_history": ("installed_rank",),
}
SECONDARY_INDEXES = {
    "paper_write_requests": {"idx_paper_write_requests_paper": ("paper_id",)},
    "ape_papers_schema_history": {"ape_papers_schema_history_s_idx": ("success",)},
}


def mysql(args, sql):
    command = [str(args.mysql), f"--defaults-file={args.defaults_file}", "--protocol=tcp",
               "--host=127.0.0.1", f"--port={args.port}", "--batch", "--raw",
               "--skip-column-names", "--default-character-set=utf8mb4", args.schema]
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


def normalize_default(value):
    if value in (None, "NULL", "<NULL>"):
        return None
    return value.strip().strip("'").upper()


def expected_tables(contract, migrated):
    base = FULL_BASE_TABLES if contract == "full" else MINIMAL_BASE_TABLES
    return base | MIGRATION_TABLES if migrated else base


def check_identity(args):
    identity = one_row(args, """
        SELECT DATABASE(), VERSION(), @@version_comment, @@server_uuid, @@hostname,
               @@port, @@datadir, @@default_storage_engine, @@character_set_server,
               @@collation_server, @@sql_mode, @@time_zone, @@lower_case_table_names;
    """)
    (database, version, comment, server_uuid, hostname, port, datadir, engine,
     charset, collation, sql_mode, time_zone, lower_case) = identity
    require(database == args.schema, "connected schema differs from requested schema")
    require(version.split("-", 1)[0] == args.expected_version,
            f"expected MySQL {args.expected_version}, got {version}")
    require(server_uuid == args.expected_server_uuid, "unexpected MySQL server UUID")
    require(int(port) == args.expected_server_port,
            f"expected server port {args.expected_server_port}, got {port}")
    require(Path(datadir).resolve() == args.expected_datadir.resolve(), "unexpected MySQL datadir")
    require(engine == "InnoDB", f"default storage engine is {engine}, expected InnoDB")
    return {"schema": database, "version": version, "versionComment": comment,
            "serverUuid": server_uuid, "hostname": hostname, "clientPort": args.port,
            "serverPort": int(port), "datadir": str(Path(datadir).resolve()), "engine": engine,
            "charset": charset, "collation": collation, "sqlMode": sql_mode,
            "timeZone": time_zone, "lowerCaseTableNames": lower_case}


def check_tables(args, contract, migrated):
    tables = set(mysql(args, "SHOW TABLES;").splitlines())
    required = expected_tables(contract, migrated)
    missing = required - tables
    extra = tables - required - set(args.allow_extra_table)
    require(not missing, f"missing required tables: {', '.join(sorted(missing))}")
    require(not extra, f"unexpected tables: {', '.join(sorted(extra))}")
    return tables


def check_ddl(args, contract, migrated, tables):
    expected_columns = migrated_columns(contract) if migrated else (full_base_columns() if contract == "full" else minimal_columns())
    actual_rows = mysql(args, """
        SELECT table_name, column_name, column_type, is_nullable,
               COALESCE(column_default, 'NULL'), extra, COALESCE(collation_name, 'NULL')
        FROM information_schema.columns WHERE table_schema = DATABASE()
        ORDER BY table_name, ordinal_position;
    """).splitlines()
    actual = {}
    for line in actual_rows:
        table, name, ctype, nullable, default, extra, collation = line.split("\t")
        actual.setdefault(table, {})[name] = {"type": ctype, "nullable": nullable,
            "default": normalize_default(default), "extra": extra,
            "collation": None if collation == "NULL" else collation}
    for table, expected in expected_columns.items():
        require(table in actual, f"missing column metadata for {table}")
        require(set(actual[table]) == set(expected),
                f"columns for {table} differ: expected {sorted(expected)}, got {sorted(actual[table])}")
        for name, spec in expected.items():
            found = actual[table][name]
            for key in ("type", "nullable", "default", "extra"):
                expected_value = normalize_default(spec[key]) if key == "default" else spec[key]
                require(found[key] == expected_value,
                        f"{table}.{name} {key} differs: expected {expected_value!r}, got {found[key]!r}")
            if spec["collation"] is not None:
                require(found["collation"] == spec["collation"],
                        f"{table}.{name} collation differs: expected {spec['collation']}, got {found['collation']}")

    table_rows = mysql(args, """
        SELECT table_name, engine, table_collation FROM information_schema.tables
        WHERE table_schema = DATABASE() ORDER BY table_name;
    """).splitlines()
    for line in table_rows:
        table, engine, table_collation = line.split("\t")
        require(engine == "InnoDB", f"{table} engine is {engine}, expected InnoDB")
        if contract == "full":
            require(table_collation == TABLE_COLLATION,
                    f"{table} collation is {table_collation}, expected {TABLE_COLLATION}")

    index_rows = mysql(args, """
        SELECT table_name, index_name, non_unique, seq_in_index, column_name, index_type
        FROM information_schema.statistics WHERE table_schema = DATABASE()
        ORDER BY table_name, index_name, seq_in_index;
    """).splitlines()
    indexes = {}
    for line in index_rows:
        table, name, non_unique, seq, column_name, index_type = line.split("\t")
        indexes.setdefault((table, name), {"columns": [], "nonUnique": non_unique, "type": index_type})["columns"].append(column_name)
    for table, expected_primary in PRIMARY_KEYS.items():
        if table not in tables:
            continue
        key = (table, "PRIMARY")
        require(key in indexes, f"{table} is missing PRIMARY KEY")
        index = indexes[key]
        require(tuple(index["columns"]) == expected_primary,
                f"{table} PRIMARY KEY differs: expected {expected_primary}, got {index['columns']}")
        require(index["nonUnique"] == "0" and index["type"] == "BTREE",
                f"{table} PRIMARY KEY must be unique BTREE")
    for table, expected_indexes in SECONDARY_INDEXES.items():
        if table not in tables:
            continue
        for name, expected_columns in expected_indexes.items():
            key = (table, name)
            require(key in indexes, f"{table} is missing index {name}")
            index = indexes[key]
            require(tuple(index["columns"]) == expected_columns,
                    f"{name} columns differ: expected {expected_columns}, got {index['columns']}")
            require(index["nonUnique"] == "1" and index["type"] == "BTREE",
                    f"{name} must be a non-unique BTREE index")

    fk_rows = mysql(args, """
        SELECT k.table_name, k.constraint_name, k.column_name,
               k.referenced_table_name, k.referenced_column_name,
               r.delete_rule, r.update_rule
        FROM information_schema.key_column_usage k
        JOIN information_schema.referential_constraints r
          ON r.constraint_schema = k.constraint_schema
         AND r.constraint_name = k.constraint_name AND r.table_name = k.table_name
        WHERE k.table_schema = DATABASE()
        ORDER BY k.table_name, k.constraint_name, k.ordinal_position;
    """).splitlines()
    foreign_keys = []
    allowed_pairs = {("papers", "office_id", "offices", "id"),
                     ("paper_logs", "office_id", "offices", "id")}
    for line in fk_rows:
        table, constraint_name, local, ref_table, ref_column, delete_rule, update_rule = line.split("\t")
        require((table, local, ref_table, ref_column) in allowed_pairs,
                f"unexpected foreign key {constraint_name}: {table}.{local} -> {ref_table}.{ref_column}")
        require(delete_rule in ("RESTRICT", "NO ACTION") and update_rule in ("RESTRICT", "NO ACTION"),
                f"foreign key {constraint_name} has unsafe actions {delete_rule}/{update_rule}")
        foreign_keys.append({"table": table, "constraint": constraint_name, "column": local,
                             "referencedTable": ref_table, "referencedColumn": ref_column,
                             "deleteRule": delete_rule, "updateRule": update_rule})

    ddl_hashes = {}
    for table in sorted(tables):
        row = mysql(args, f"SHOW CREATE TABLE `{table}`;").split("\t", 1)
        require(len(row) == 2 and row[0] == table, f"SHOW CREATE TABLE failed for {table}")
        create_sql = re.sub(r"\s+", " ", row[1]).strip()
        require("ENGINE=InnoDB" in create_sql, f"SHOW CREATE for {table} is not InnoDB")
        if contract == "full":
            require("DEFAULT CHARSET=utf8mb4" in create_sql and "COLLATE=utf8mb4_unicode_ci" in create_sql,
                    f"SHOW CREATE for {table} has unexpected character set")
        ddl_hashes[table] = hashlib.sha256(create_sql.encode()).hexdigest()
    return ddl_hashes, foreign_keys


def check_history(args, tables):
    if "ape_papers_schema_history" not in tables:
        require(not args.require_migrations, "Flyway history is required after migrations")
        return []
    require(args.require_migrations, "Flyway history exists before migrations")
    require(args.expected_flyway_user, "--expected-flyway-user is required with --require-migrations")
    rows = mysql(args, """
        SELECT installed_rank, version, description, type, script, checksum,
               installed_by, installed_on, execution_time, success
        FROM ape_papers_schema_history ORDER BY installed_rank;
    """).splitlines()
    require(len(rows) == 4, f"expected exactly 4 Flyway rows, got {len(rows)}")
    expected = [("1", "0", "<< Flyway Baseline >>", "BASELINE", "<< Flyway Baseline >>", None),
                ("2", "1", "add paper version", "SQL", "V1__add_paper_version.sql", EXPECTED_FLYWAY_CHECKSUMS["1"]),
                ("3", "2", "create paper write requests", "SQL", "V2__create_paper_write_requests.sql", EXPECTED_FLYWAY_CHECKSUMS["2"]),
                ("4", "3", "widen paper log text", "SQL", "V3__widen_paper_log_text.sql", EXPECTED_FLYWAY_CHECKSUMS["3"])]
    normalized = []
    for line, required_row in zip(rows, expected):
        values = line.split("\t")
        require(len(values) == 10, "Flyway history row has unexpected column count")
        rank, version, description, kind, script, checksum, installed_by, installed_on, execution_time, success = values
        required_rank, required_version, required_description, required_kind, required_script, required_checksum = required_row
        require((rank, version, description, kind, script) ==
                (required_rank, required_version, required_description, required_kind, required_script),
                f"unexpected Flyway row {values[:5]}")
        require((None if checksum == "NULL" else checksum) == required_checksum,
                f"Flyway checksum for V{version} differs")
        require(installed_by == args.expected_flyway_user,
                f"Flyway installed_by for V{version} differs")
        require(installed_on and execution_time.isdigit() and int(execution_time) >= 0 and success == "1",
                f"Flyway row V{version} is incomplete or failed")
        normalized.append({"rank": int(rank), "version": version,
                           "checksum": None if checksum == "NULL" else int(checksum),
                           "installedBy": installed_by, "executionTime": int(execution_time), "success": int(success)})
    return normalized


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysql", type=Path, default=Path("/usr/bin/mysql"))
    parser.add_argument("--defaults-file", type=Path, required=True)
    parser.add_argument("--schema", required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--expected-server-port", type=int, required=True)
    parser.add_argument("--expected-server-uuid", required=True)
    parser.add_argument("--expected-version", default="5.7.42")
    parser.add_argument("--expected-datadir", type=Path, required=True)
    parser.add_argument("--expected-flyway-user")
    parser.add_argument("--allow-extra-table", action="append", default=[])
    parser.add_argument("--contract", choices=("full", "papers-minimal"), default="full")
    parser.add_argument("--require-migrations", action="store_true")
    args = parser.parse_args()
    try:
        require(re.fullmatch(r"ape_[A-Za-z0-9_]+", args.schema), "refusing a non-laboratory schema name")
        require(args.port > 0 and args.port != 8088, "invalid MySQL test port")
        require(args.defaults_file.is_file(), "defaults file is missing")
        require(args.defaults_file.stat().st_mode & 0o077 == 0, "defaults file must be mode 0600")
        require(args.mysql.is_file(), "mysql client is missing")
        identity = check_identity(args)
        tables = check_tables(args, args.contract, args.require_migrations)
        ddl_hashes, foreign_keys = check_ddl(args, args.contract, args.require_migrations, tables)
        history = check_history(args, tables)
        print(json.dumps({**identity, "contract": args.contract, "tables": sorted(tables),
                          "ddlHashes": ddl_hashes, "foreignKeys": foreign_keys,
                          "flywayHistory": history, "migrationsRequired": args.require_migrations},
                         ensure_ascii=False, sort_keys=True))
    except (OSError, RuntimeError, subprocess.SubprocessError) as error:
        print(f"PREFLIGHT FAILED: {error}", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
