# P1-4G11-B.1.1 — укрепленный Production Backup Read-only Inspection Pack

## Назначение и границы

Пакет предназначен для read-only проверки с отдельным разрешением оператора.
Команды не выполнялись из репозитория и не подключаются к production автоматически.
Runner не запускает backup, restore или PITR, не изменяет MySQL, не запускает сервисы
и не удаляет файлы. Не используются set -x, вывод unit-файлов, Environment,
паролей, credentials или необезличенных путей.

Локальное состояние репозитория: ветка feature/papers-redesign, HEAD
f2639b95a1489520fe6771d52191b4d4e0cf4e03. Production и VPS этим не подтверждаются.

## SQL read-only блок

    mysql --protocol=socket -u audit_ro -p --batch --table

    SELECT
        VERSION() AS version,
        @@version_comment AS version_comment,
        @@hostname AS hostname,
        @@global.server_id AS server_id,
        @@global.server_uuid AS server_uuid,
        @@global.time_zone AS global_time_zone,
        @@session.time_zone AS session_time_zone,
        @@system_time_zone AS system_time_zone,
        NOW() AS server_now,
        UTC_TIMESTAMP() AS utc_now,
        TIMEDIFF(NOW(), UTC_TIMESTAMP()) AS utc_offset;

    SHOW VARIABLES
    WHERE Variable_name IN (
        'log_bin', 'log_bin_basename', 'log_bin_index', 'binlog_format',
        'binlog_row_image', 'binlog_checksum', 'server_id', 'server_uuid',
        'sync_binlog', 'expire_logs_days', 'binlog_expire_logs_seconds',
        'gtid_mode', 'enforce_gtid_consistency', 'log_slave_updates',
        'max_binlog_size', 'datadir', 'time_zone', 'system_time_zone'
    );

    SHOW MASTER STATUS;
    SHOW BINARY LOGS;

В MySQL 5.7.42 отсутствие binlog_expire_logs_seconds ожидаемо. Не передавать
в отчёт необезличенные hostname, UUID, datadir или имена binary log.

## Входные параметры

Значения заменяются только на разрешённые локальные или синтетические пути:

    AUDIT_ROOTS=(
      "/var/backups"
      "/srv/backups with spaces"
    )
    DUMP_FILE="/path/to/approved/dump.sql.gz"
    BINLOG_FILE="/path/to/approved/binlog.000001"
    EXPECTED_SHA256_FILE=""

AUDIT_ROOTS является Bash-массивом и используется только через
AUDIT_ROOTS[@], поэтому пробелы в путях сохраняются. DUMP_FILE и BINLOG_FILE
проверяются до чтения. EXPECTED_SHA256_FILE пуст, если доверенный checksum
отсутствует. Его содержимое никогда не печатается.

## Основной read-only runner

Этот единственный Bash-фрагмент предназначен для bash -n и ShellCheck.
Runner использует точную Bash-экспансию PIPESTATUS[*] непосредственно после
каждого pipeline.

    #!/usr/bin/env bash
    set -u
    STATUS=complete
    ERROR_COUNT=0
    OBSERVED_BACKUP_FILES=0

    set +m
    shopt -s lastpipe 2>/dev/null || {
      STATUS=failed
      ERROR_COUNT=$((ERROR_COUNT + 1))
      printf '%s\n' 'diagnostic=lastpipe_unavailable'
    }

    AUDIT_ROOTS=(
      "/var/backups"
      "/srv/backups with spaces"
    )
    DUMP_FILE="/path/to/approved/dump.sql.gz"
    BINLOG_FILE="/path/to/approved/binlog.000001"
    EXPECTED_SHA256_FILE=""

    diag() { printf 'diagnostic=%s\n' "$1"; }
    mark_partial() {
      [ "$STATUS" = complete ] && STATUS=partial
      ERROR_COUNT=$((ERROR_COUNT + 1))
    }
    mark_failed() {
      STATUS=failed
      ERROR_COUNT=$((ERROR_COUNT + 1))
    }
    require_readable_file() {
      file=$1
      label=$2
      if [ ! -f "$file" ] || [ ! -r "$file" ]; then
        diag "$(printf '%s_unreadable' "$label")"
        mark_failed
        return 1
      fi
      return 0
    }
    require_readable_root() {
      root=$1
      if [ ! -d "$root" ] || [ ! -r "$root" ] || [ ! -x "$root" ]; then
        diag root_unreadable
        mark_partial
        return 1
      fi
      return 0
    }

    if ! command -v openssl >/dev/null 2>&1; then
      diag openssl_tool_missing
      mark_failed
    fi
    AUDIT_KEY=$(od -An -N32 -tx1 /dev/urandom 2>/dev/null | tr -d '[:space:]')
    [ -n "$AUDIT_KEY" ] || { diag audit_key_empty; mark_failed; }

    hash_path() {
      path_value=$1
      digest=$(printf '%s' "$path_value" |
        openssl dgst -sha256 -hmac "$AUDIT_KEY" 2>/dev/null) || {
        diag path_hash_failed
        mark_failed
        return 1
      }
      printf '%s' "$digest" | awk '{ print substr($NF, 1, 16) }'
    }

    validate_archive() {
      file=$1
      case "$file" in
        *.sql) return 0 ;;
        *.sql.gz)
          command -v gzip >/dev/null 2>&1 || return 2
          gzip -t -- "$file" 2>/dev/null
          return $?
          ;;
        *.sql.xz)
          command -v xz >/dev/null 2>&1 || return 2
          xz -t -- "$file" 2>/dev/null
          return $?
          ;;
        *.sql.zst)
          command -v zstd >/dev/null 2>&1 || return 2
          zstd -t -- "$file" 2>/dev/null
          return $?
          ;;
        *.tar.gz)
          command -v tar >/dev/null 2>&1 || return 2
          tar -tzf "$file" >/dev/null 2>&1
          return $?
          ;;
        *.tar.xz)
          command -v tar >/dev/null 2>&1 || return 2
          tar -tJf "$file" >/dev/null 2>&1
          return $?
          ;;
        *.tar.zst)
          command -v tar >/dev/null 2>&1 || return 2
          command -v zstd >/dev/null 2>&1 || return 2
          tar --use-compress-program=zstd -tf "$file" >/dev/null 2>&1
          return $?
          ;;
        *.tar)
          command -v tar >/dev/null 2>&1 || return 2
          tar -tf "$file" >/dev/null 2>&1
          return $?
          ;;
        *.xb|*.xbstream|*.gpg|*.age)
          return 2
          ;;
        *)
          return 2
          ;;
      esac
    }

    compare_expected_checksum() {
      file=$1
      actual=$2
      [ -z "$EXPECTED_SHA256_FILE" ] && { printf '%s\n' not_checked; return 0; }
      if [ ! -f "$EXPECTED_SHA256_FILE" ] || [ ! -r "$EXPECTED_SHA256_FILE" ]; then
        diag expected_checksum_unreadable
        mark_partial
        printf '%s\n' unavailable
        return 0
      fi
      expected=$(head -n 1 -- "$EXPECTED_SHA256_FILE" 2>/dev/null) || {
        diag expected_checksum_read_failed
        mark_partial
        printf '%s\n' unavailable
        return 0
      }
      if ! printf '%s' "$expected" | grep -Eq '^[0-9A-Fa-f]{64}$'; then
        diag expected_checksum_invalid
        mark_partial
        printf '%s\n' invalid
      elif [ "$expected" = "$actual" ]; then
        printf '%s\n' match
      else
        diag checksum_mismatch
        mark_partial
        printf '%s\n' mismatch
      fi
    }

    inspect_backup_file() {
      file=$1
      OBSERVED_BACKUP_FILES=$((OBSERVED_BACKUP_FILES + 1))
      path_id=$(hash_path "$file") || return
      epoch=$(stat -c '%Y' -- "$file" 2>/dev/null) || { diag stat_failed; mark_partial; return; }
      size=$(stat -c '%s' -- "$file" 2>/dev/null) || { diag stat_failed; mark_partial; return; }
      modified_utc=$(date -u -d "@$epoch" '+%Y-%m-%dT%H:%M:%SZ' 2>/dev/null) ||
        { diag utc_conversion_failed; mark_partial; return; }
      sha_output=$(sha256sum -- "$file" 2>/dev/null) ||
        { diag sha256_failed; mark_partial; return; }
      checksum=$(printf '%s\n' "$sha_output" | awk '{ print $1 }')
      validate_archive "$file"
      archive_rc=$?
      case "$archive_rc" in
        0) format_status=valid ;;
        2) format_status=unsupported; diag archive_check_unsupported; mark_partial ;;
        *) format_status=invalid; diag archive_check_failed; mark_partial ;;
      esac
      checksum_status=$(compare_expected_checksum "$file" "$checksum")
      printf 'backup_file_id=%s size=%s modified_utc=%s sha256=%s format=%s checksum=%s\n' \
        "$path_id" "$size" "$modified_utc" "$checksum" "$format_status" "$checksum_status"
    }

    scan_root() {
      root=$1
      require_readable_root "$root" || return
      root_id=$(hash_path "$root") || return
      printf 'root_id=%s status=readable\n' "$root_id"
      find "$root" -xdev -type f \
        \( -iname '*.sql' -o -iname '*.sql.gz' -o -iname '*.sql.xz' \
           -o -iname '*.sql.zst' -o -iname '*.tar' -o -iname '*.tar.gz' \
           -o -iname '*.tar.xz' -o -iname '*.tar.zst' -o -iname '*.gpg' \
           -o -iname '*.age' -o -iname '*.xb' -o -iname '*.xbstream' \) \
        -print0 2>/dev/null |
        while IFS= read -r -d '' file; do inspect_backup_file "$file"; done
      pipe_status_line="${PIPESTATUS[*]}"
      set -- $pipe_status_line
      [ "$1" -eq 0 ] || { diag find_failed; mark_partial; }
    }

    stream_dump() {
      case "$DUMP_FILE" in
        *.sql) cat -- "$DUMP_FILE" 2>/dev/null ;;
        *.sql.gz) command -v gzip >/dev/null 2>&1 || return 3; gzip -cd -- "$DUMP_FILE" 2>/dev/null ;;
        *.sql.xz) command -v xz >/dev/null 2>&1 || return 3; xz -cd -- "$DUMP_FILE" 2>/dev/null ;;
        *.sql.zst) command -v zstd >/dev/null 2>&1 || return 3; zstd -cd -- "$DUMP_FILE" 2>/dev/null ;;
        *) return 2 ;;
      esac
    }

    check_table_marker() {
      table_name=$1
      quote_char=$(printf '\140')
      table_pattern=$(printf \
        '^[[:space:]]*CREATE[[:space:]]+TABLE[[:space:]]+(IF[[:space:]]+NOT[[:space:]]+EXISTS[[:space:]]+)?(%s%s%s|%s)([[:space:]]|\()' \
        "$quote_char" "$table_name" "$quote_char" "$table_name")
      command -v grep >/dev/null 2>&1 || {
        printf 'table=%s status=unsupported\n' "$table_name"
        diag grep_tool_missing
        mark_failed
        return
      }
      stream_dump | grep -Eim1 -- "$table_pattern" >/dev/null 2>/dev/null
      pipe_status_line="${PIPESTATUS[*]}"
      set -- $pipe_status_line
      source_rc=$1
      grep_rc=$2
      if [ "$source_rc" -eq 0 ] && [ "$grep_rc" -eq 0 ]; then
        printf 'table=%s status=present\n' "$table_name"
      elif [ "$source_rc" -eq 0 ] && [ "$grep_rc" -eq 1 ]; then
        printf 'table=%s status=missing\n' "$table_name"
        mark_failed
      elif [ "$source_rc" -eq 2 ] || [ "$source_rc" -eq 3 ]; then
        printf 'table=%s status=unsupported\n' "$table_name"
        mark_failed
      else
        printf 'table=%s status=unreadable\n' "$table_name"
        mark_failed
      fi
    }

    check_binlog() {
      require_readable_file "$BINLOG_FILE" binlog_file || return
      command -v mysqlbinlog >/dev/null 2>&1 || {
        diag mysqlbinlog_tool_missing
        mark_failed
        return
      }
      mysqlbinlog --verify-binlog-checksum -- "$BINLOG_FILE" >/dev/null 2>/dev/null
      [ "$?" -eq 0 ] && printf '%s\n' binlog_checksum=valid ||
        { diag binlog_checksum_failed; mark_partial; printf '%s\n' binlog_checksum=invalid; }
    }

    for root in "${AUDIT_ROOTS[@]}"; do scan_root "$root"; done

    if require_readable_file "$DUMP_FILE" dump_file; then
      for table_name in papers offices paper_logs paper_write_requests users roles tariffs; do
        check_table_marker "$table_name"
      done
    fi
    check_binlog
    printf 'inventory_status=%s errors=%s backup_files_observed=%s\n' \
      "$STATUS" "$ERROR_COUNT" "$OBSERVED_BACKUP_FILES"

Экспансия PIPESTATUS[*] считывается непосредственно после pipeline. Это
сохраняет коды возврата find и обоих этапов pipeline без вывода путей. Keyed
hash создаётся из случайного ключа в памяти и не сохраняется.

Таблица статусов строгая:

- present — поток прочитан и совпал с якорным DDL;
- missing — поток прочитан, но DDL таблицы отсутствует, итог failed;
- unreadable — чтение файла или распаковка завершились ошибкой;
- unsupported — формат или необходимый инструмент не поддержан.

Поддерживаются CREATE TABLE, CREATE TABLE IF NOT EXISTS, имена с обратными
кавычками и имена без кавычек. Якорь требует начало DDL-строки и разделитель
или открывающую скобку после имени. Неподдержанные контейнеры не подтверждают
наличие таблиц.

Недоступный root даёт partial. Нулевое число найденных файлов на доступных
корнях не является доказательством отсутствия backup.

## Cron

Проверяются текущий пользователь и root. Сервисные аккаунты требуют отдельного
разрешения и отдельного списка. Поиск нечувствителен к регистру и исключает
пустые строки, комментарии и строки переменных окружения:

    readonly CRON_PATTERN='backup|mysqldump|mysqlpump|mysqlbinlog|restic|borg|rclone|rsync|pitr'

    count_matching_cron() {
      awk -v pattern="$CRON_PATTERN" '
        BEGIN { IGNORECASE = 1 }
        /^[[:space:]]*#/ || NF == 0 { next }
        /^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=/ { next }
        $0 ~ pattern { count++ }
        END { print count + 0 }
      '
    }

    if crontab -l >/dev/null 2>&1; then
      printf 'user_crontab_matching_jobs=%s\n' "$(crontab -l 2>/dev/null | count_matching_cron)"
    else
      printf '%s\n' 'user_crontab=unavailable_or_empty'
    fi

    if sudo -n crontab -l >/dev/null 2>&1; then
      printf 'root_crontab_matching_jobs=%s\n' "$(sudo -n crontab -l 2>/dev/null | count_matching_cron)"
    else
      printf '%s\n' 'root_crontab=unavailable_without_interactive_privilege'
    fi

sudo -n не запрашивает пароль интерактивно, но вызов может попасть в системный
audit log. Строки crontab в отчёт не включаются. Для cron.d и cron.* оператор
применяет тот же фильтр к каждому файлу и фиксирует ошибки доступа как partial.

## Systemd

Полный список timers:

    systemctl list-timers --all --no-pager

Список установленных units:

    systemctl list-unit-files --type=timer --no-pager --no-legend

Имя конкретного timer берётся из фактического вывода, например:

    systemctl show ape-backup.timer \
      --property=Id,UnitFileState,ActiveState,LastTriggerUSec,NextElapseUSecRealtime

Не копировать literal placeholder. Не использовать systemctl cat,
Environment или полный unit-файл.

## Репозитории и пути

Перед заполнением AUDIT_ROOTS получить только локальный список mount points:

    findmnt -rn -o TARGET,FSTYPE

Сырые TARGET не включать в отчёт. Сопоставлять их с keyed root_id. Признаки
Restic/Borg ищутся по структуре каталогов, а не по стандартному имени.
Наличие rclone, restic, borg или rsync не подтверждает off-host backup без
обезличенного доказательства времени и размера удалённого объекта.

## Целостность и нагрузка

modified_utc вычисляется через stat epoch и date -u. SHA-256 текущего файла
отделён от сравнения с EXPECTED_SHA256_FILE. mismatch, invalid и unavailable
помечаются отдельно.

gzip, XZ, Zstandard и tar читаются полностью и могут создать заметную IO- и
дисковую нагрузку. xb, xbstream, gpg и age получают unsupported без специальных
инструментов или ключа.

Ошибки stat, sha256sum, gzip, xz, zstd, tar, grep, zgrep, find и mysqlbinlog
подавляются в stderr, но дают diagnostic-код. Таким образом, stderr runner-а не
содержит исходных путей, а неполная инвентаризация не скрывается.

## PITR

PITR готов только если полный backup имеет UTC-время, SHA-256 и binlog/GTID
координату, log_bin включён, binary logs покрывают целевую минуту без пропусков,
а backup восстанавливается на отдельный MySQL 5.7.42 с другим datadir,
server_uuid, портом и учётными записями. На clone применяются binlog до цели,
после чего сверяются papers, остатки, версии, paper_logs,
paper_write_requests и receipts. Повтор UUID не должен создавать второе
изменение остатка, журнал или receipt. Реальное восстановление этим пакетом
не выполняется.

## Синтетические проверки

Только локальные синтетические файлы:

1. SQL с обратными кавычками.
2. SQL без кавычек.
3. CREATE TABLE IF NOT EXISTS.
4. sql, sql.gz, sql.xz и sql.zst.
5. Отсутствующие и unreadable DUMP_FILE/BINLOG_FILE.
6. Путь с пробелом.
7. Повреждённый архив.
8. Недоступный root со статусом partial.
9. stdout и stderr без исходных путей.
10. Trusted checksum match и mismatch.

На Windows WSL получил отказ доступа, Git Bash не инициализируется, ShellCheck,
gzip, xz и zstd недоступны. Поэтому bash -n, ShellCheck и реальные компрессорные
прогоны здесь не объявляются успешными. Их нужно выполнить в изолированном Linux
окружении.

## Чек-лист

- [ ] AUDIT_ROOTS задан массивом и проверяет пути с пробелами.
- [ ] DUMP_FILE и BINLOG_FILE проверяются до чтения.
- [ ] Keyed hash не выводится и не сохраняется.
- [ ] SQL-статусы present, missing, unreadable и unsupported различаются.
- [ ] CREATE TABLE, IF NOT EXISTS, quoted и unquoted имена проверены.
- [ ] Проверены sql, gzip, XZ и Zstandard.
- [ ] find и другие коды возврата фиксируются.
- [ ] Выводится complete, partial или failed.
- [ ] Проверены текущий пользователь и root cron.
- [ ] Комментарии и Environment исключены.
- [ ] Все timers перечислены без unit-файлов и Environment.
- [ ] SHA-256 и trusted checksum разделены.
- [ ] Время файлов в UTC.
- [ ] IO-нагрузка архивных проверок учтена.
- [ ] stdout и stderr не содержат исходных путей.
- [ ] bash -n и ShellCheck выполнены в изолированном Linux.
- [ ] Production, VPS, backup, restore и PITR не использовались.
