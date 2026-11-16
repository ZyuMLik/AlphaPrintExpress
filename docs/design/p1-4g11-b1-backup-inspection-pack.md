# P1-4G11-B.1.1 — укрепленный Production Backup Read-only Inspection Pack

## Назначение и границы

Пакет предназначен для read-only проверки с отдельным разрешением оператора.
Команды не выполнялись из репозитория и не подключаются к production автоматически.
Runner не запускает backup, restore или PITR, не изменяет MySQL, не запускает сервисы
и не удаляет файлы. Не используются set -x, вывод unit-файлов, Environment,
паролей, credentials или необезличенных путей.

Локальное состояние репозитория по последнему предоставленному оператором скриншоту: ветка
feature/papers-redesign, HEAD `6a13592`; `origin/feature/papers-redesign` совпадает с HEAD,
рабочее дерево чистое. Это подтверждает только Git-состояние, но не состояние production/VPS.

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

Параметры задаются ровно один раз — в конфигурационном блоке в начале
основного runner ниже. Перед запуском оператор заменяет только значения в этом
блоке на документированные и разрешённые пути. Не создавайте вторую копию
конфигурации: runner не должен перезаписывать настройки после их задания.

`AUDIT_ROOTS` — Bash-массив; пробелы в элементах сохраняются. `DUMP_FILE` и
`BINLOG_FILE` проверяются до чтения. `EXPECTED_SHA256_FILE` оставляется пустым,
если доверенный checksum отсутствует. Если он задан, первая строка файла должна
содержать ровно 64 шестнадцатеричных символа без имени файла; содержимое файла
в отчёт не выводится. Регистр hex-символов не имеет значения.

## Основной read-only runner

Этот единственный Bash-фрагмент предназначен для bash -n и ShellCheck.
Для двух критических потоков — `find | while` и `stream_dump | grep` — runner
считывает PIPESTATUS[*] непосредственно после pipeline.

    #!/usr/bin/env bash
    set -u
    STATUS=complete
    ERROR_COUNT=0
    OBSERVED_BACKUP_FILES=0
    DUMP_CHECKSUM_VERIFIED=0

    # Единственный конфигурационный блок. Оператор меняет значения только здесь.
    AUDIT_ROOTS=(
      "/var/backups"
      "/srv/backups with spaces"
    )
    DUMP_FILE="/path/to/approved/dump.sql.gz"
    BINLOG_FILE="/path/to/approved/binlog.000001"
    EXPECTED_SHA256_FILE=""

    set +m
    shopt -s lastpipe 2>/dev/null || {
      STATUS=failed
      ERROR_COUNT=$((ERROR_COUNT + 1))
      printf '%s\n' 'diagnostic=lastpipe_unavailable'
    }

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
      [ -n "${AUDIT_KEY:-}" ] || return 1
      path_value=$1
      digest=$(printf '%s' "$path_value" |
        openssl dgst -sha256 -hmac "$AUDIT_KEY" 2>/dev/null) || return 1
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

    CHECKSUM_STATUS=not_checked
    compare_expected_checksum() {
      actual=$1
      CHECKSUM_STATUS=not_checked
      [ -z "$EXPECTED_SHA256_FILE" ] && return 0
      if [ ! -f "$EXPECTED_SHA256_FILE" ] || [ ! -r "$EXPECTED_SHA256_FILE" ]; then
        diag expected_checksum_unreadable
        mark_partial
        CHECKSUM_STATUS=unavailable
        return 0
      fi
      expected=$(head -n 1 -- "$EXPECTED_SHA256_FILE" 2>/dev/null) || {
        diag expected_checksum_read_failed
        mark_partial
        CHECKSUM_STATUS=unavailable
        return 0
      }
      expected=$(printf '%s' "$expected" | tr '[:upper:]' '[:lower:]')
      actual_normalized=$(printf '%s' "$actual" | tr '[:upper:]' '[:lower:]')
      if ! printf '%s' "$expected" | grep -Eq '^[0-9a-f]{64}$'; then
        diag expected_checksum_invalid
        mark_partial
        CHECKSUM_STATUS=invalid
      elif [ "$expected" = "$actual_normalized" ]; then
        CHECKSUM_STATUS=match
      else
        diag checksum_mismatch
        mark_failed
        CHECKSUM_STATUS=mismatch
      fi
    }

    inspect_backup_file() {
      file=$1
      OBSERVED_BACKUP_FILES=$((OBSERVED_BACKUP_FILES + 1))
      path_id=$(hash_path "$file") || { diag path_hash_failed; mark_failed; return; }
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
        *) format_status=invalid; diag archive_check_failed; mark_failed ;;
      esac
      checksum_status=not_checked
      if [ -n "$EXPECTED_SHA256_FILE" ] && [ "$file" -ef "$DUMP_FILE" ]; then
        compare_expected_checksum "$checksum"
        checksum_status=$CHECKSUM_STATUS
        DUMP_CHECKSUM_VERIFIED=1
      fi
      printf 'backup_file_id=%s size=%s modified_utc=%s sha256=%s format=%s checksum=%s\n' \
        "$path_id" "$size" "$modified_utc" "$checksum" "$format_status" "$checksum_status"
    }

    scan_root() {
      root=$1
      require_readable_root "$root" || return
      root_id=$(hash_path "$root") || { diag path_hash_failed; mark_failed; return; }
      printf 'root_id=%s status=readable\n' "$root_id"
      find "$root" -xdev -type f \
        \( -iname '*.sql' -o -iname '*.sql.gz' -o -iname '*.sql.xz' \
           -o -iname '*.sql.zst' -o -iname '*.tar' -o -iname '*.tar.gz' \
           -o -iname '*.tar.xz' -o -iname '*.tar.zst' -o -iname '*.gpg' \
           -o -iname '*.age' -o -iname '*.xb' -o -iname '*.xbstream' \) \
        -print0 2>/dev/null |
        while IFS= read -r -d '' file; do inspect_backup_file "$file"; done
      pipe_status=("${PIPESTATUS[@]}")
      find_rc=${pipe_status[0]}
      scan_loop_rc=${pipe_status[1]}
      [ "$find_rc" -eq 0 ] || { diag find_failed; mark_partial; }
      [ "$scan_loop_rc" -eq 0 ] || { diag backup_scan_loop_failed; mark_partial; }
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
        mark_partial
        return
      }
      stream_dump | grep -Ei -- "$table_pattern" >/dev/null 2>/dev/null
      pipe_status=("${PIPESTATUS[@]}")
      source_rc=${pipe_status[0]}
      grep_rc=${pipe_status[1]}
      if [ "$source_rc" -eq 0 ] && [ "$grep_rc" -eq 0 ]; then
        printf 'table=%s status=present\n' "$table_name"
      elif [ "$source_rc" -eq 0 ] && [ "$grep_rc" -eq 1 ]; then
        printf 'table=%s status=missing\n' "$table_name"
        mark_failed
      elif [ "$source_rc" -eq 2 ] || [ "$source_rc" -eq 3 ]; then
        printf 'table=%s status=unsupported\n' "$table_name"
        mark_partial
      else
        printf 'table=%s status=unreadable\n' "$table_name"
        mark_failed
      fi
    }

    check_binlog() {
      require_readable_file "$BINLOG_FILE" binlog_file || return
      command -v mysqlbinlog >/dev/null 2>&1 || {
        diag mysqlbinlog_tool_missing
        mark_partial
        return
      }
      if mysqlbinlog --verify-binlog-checksum -- "$BINLOG_FILE" >/dev/null 2>/dev/null; then
        printf '%s\n' binlog_checksum=valid
      else
        diag binlog_checksum_failed
        mark_failed
        printf '%s\n' binlog_checksum=invalid
      fi
    }

    for root in "${AUDIT_ROOTS[@]}"; do scan_root "$root"; done

    if require_readable_file "$DUMP_FILE" dump_file; then
      if [ -n "$EXPECTED_SHA256_FILE" ] && [ "$DUMP_CHECKSUM_VERIFIED" -eq 0 ]; then
        dump_sha_output=$(sha256sum -- "$DUMP_FILE" 2>/dev/null) || {
          diag dump_sha256_failed
          mark_partial
          dump_sha_output=""
        }
        if [ -n "$dump_sha_output" ]; then
          dump_checksum=$(printf '%s\n' "$dump_sha_output" | awk '{ print $1 }')
          compare_expected_checksum "$dump_checksum"
          printf 'dump_trusted_checksum=%s\n' "$CHECKSUM_STATUS"
        fi
      elif [ -n "$EXPECTED_SHA256_FILE" ]; then
        printf 'dump_trusted_checksum=%s\n' "$CHECKSUM_STATUS"
      fi
      for table_name in papers offices paper_logs paper_write_requests users roles tariffs; do
        check_table_marker "$table_name"
      done
    fi
    check_binlog
    printf 'inventory_status=%s errors=%s backup_files_observed=%s\n' \
      "$STATUS" "$ERROR_COUNT" "$OBSERVED_BACKUP_FILES"
    case "$STATUS" in
      complete) exit 0 ;;
      partial) exit 2 ;;
      failed) exit 1 ;;
      *) exit 3 ;;
    esac

Для двух критических pipeline PIPESTATUS[*] считывается немедленно: для
инвентаризации проверяются коды find и цикла обработки; для SQL — коды
распаковщика/источника и grep. В коротких преобразованиях используется статус
последней команды, а пустые результаты ключевой генерации и чтения checksum
проверяются отдельно. SQL-поток читается до конца: grep не использует
-m1, поэтому не закрывает pipe раньше времени и не вызывает SIGPIPE у
распаковщика. Keyed hash создаётся из случайного ключа в памяти и не сохраняется.
Функции hash_path и compare_expected_checksum не меняют общий статус внутри
command substitution: первая только возвращает идентификатор, вторая записывает
результат в CHECKSUM_STATUS в текущем shell.

Таблица статусов строгая:

- present — поток прочитан и совпал с якорным DDL; это подтверждает только наличие DDL-маркера, но не полноту строк данных или успешность restore;
- missing — поток прочитан, но DDL таблицы отсутствует, итог failed;
- unreadable — чтение файла или распаковка завершились ошибкой;
- unsupported — формат или необходимый инструмент не поддержан; общий статус partial.

Код завершения runner: `0` — complete, `2` — partial, `1` — failed,
`3` — неизвестное внутреннее состояние.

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
        /^[[:space:]]*#/ || NF == 0 { next }
        /^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=/ { next }
        tolower($0) ~ tolower(pattern) { count++ }
        END { print count + 0 }
      '
    }

    if user_cron=$(crontab -l 2>/dev/null); then
      printf 'user_crontab_matching_jobs=%s\n' "$(printf '%s\n' "$user_cron" | count_matching_cron)"
    else
      printf '%s\n' 'user_crontab=unavailable_or_empty'
    fi

    if root_cron=$(sudo -n crontab -l 2>/dev/null); then
      printf 'root_crontab_matching_jobs=%s\n' "$(printf '%s\n' "$root_cron" | count_matching_cron)"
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

Сырые TARGET не включать в отчёт. Сопоставлять их с keyed root_id.
Доступность инструментов можно проверить без вывода абсолютных путей:

    for tool in rclone restic borg duplicity rsync aws; do
      if command -v "$tool" >/dev/null 2>&1; then
        printf 'tool=%s status=available\n' "$tool"
      else
        printf 'tool=%s status=not_found\n' "$tool"
      fi
    done

Сам runner не открывает репозитории Restic/Borg и не читает их config, keys,
credentials или содержимое. Структурные маркеры (например, config/data/index для
Borg-подобных репозиториев и config/data/index/keys/snapshots для Restic-подобных)
могут быть только кандидатом для ручной проверки оператором. Наличие rclone,
restic, borg или rsync не подтверждает off-host backup без обезличенного
доказательства фактического удалённого объекта, времени и размера.

## Целостность и нагрузка

modified_utc вычисляется через stat epoch и date -u. SHA-256 вычисляется для
каждого найденного файла, но единственный EXPECTED_SHA256_FILE сравнивается
только с DUMP_FILE (по идентичности файла, а не по текстовому совпадению путей).
Для остальных файлов выводится checksum=not_checked. Если задан доверенный checksum,
а DUMP_FILE находится вне AUDIT_ROOTS, его SHA-256 вычисляется отдельно. Если
доверенный checksum не задан, отдельный SHA-256 для внешнего DUMP_FILE не считается.
mismatch приводит к итоговому
failed; invalid/unavailable означают, что сравнение не удалось выполнить, и дают
partial. Заглавные и строчные hex-символы нормализуются перед сравнением.

gzip, XZ, Zstandard и tar читаются полностью и могут создать заметную IO- и
дисковую нагрузку. xb, xbstream, gpg и age получают unsupported без специальных
инструментов или ключа.

Ошибки stat, sha256sum, gzip, xz, zstd, tar, grep, find и mysqlbinlog
подавляются в stderr, но дают diagnostic-код. Подтверждённое повреждение архива,
несовпадение доверенного checksum или неверная контрольная сумма binlog дают
failed. Недоступный инструмент или неполные права дают partial, если обязательная
операция не может быть выполнена. Таким образом, stderr runner-а не содержит
исходных путей, а неполная инвентаризация не скрывается.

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

### Результаты независимой проверки этой редакции

Проверки выполнены в изолированной Linux-среде на синтетических файлах; production,
VPS, реальные backup и MySQL не использовались. `mysqlbinlog` был заменён
тестовой заглушкой для проверки обработки exit code; настоящий binlog не читался:

- `bash -n` для полного runner — PASS;
- большой SQL-поток с DDL в начале и данными после него — PASS, без SIGPIPE;
- коды завершения соответствуют complete/partial/failed — PASS;
- `.sql`, `.sql.gz`, `.sql.xz`, `.sql.zst` — PASS;
- quoted, unquoted и `CREATE TABLE IF NOT EXISTS` — PASS;
- точное имя таблицы: `papers_extra` не засчитывается как `papers` — PASS;
- путь с пробелами — PASS;
- stdout/stderr не содержат исходных путей — PASS;
- Cron-фильтр с `mawk` и смешанным регистром — PASS;
- trusted SHA-256 в верхнем регистре — PASS;
- несовпадение trusted SHA-256 приводит к `inventory_status=failed` — PASS;
- один trusted checksum применяется только к DUMP_FILE при наличии других backup-файлов — PASS;
- DUMP_FILE вне AUDIT_ROOTS получает отдельную checksum-проверку — PASS;
- повреждённый gzip-архив переводит runner в failed — PASS;
- ненулевой результат mysqlbinlog-проверки переводит runner в failed (использован тестовый stub, не реальный binlog) — PASS;
- cron читается один раз на пользователя, без двойного вызова crontab/sudo — PASS;
- `git diff --check` для созданной редакции — PASS.

ShellCheck в среде проверки не установлен и поэтому не объявляется пройденным.
Перед эксплуатационным применением оператору всё равно следует выполнить
`bash -n` и ShellCheck на целевой поддерживаемой Linux-системе, а также проверить
версии gzip/XZ/Zstandard и mysqlbinlog. Это не заменяет отдельный restore/PITR.

## Изменения редакции B.1.1

1. Удалён `grep -m1`: поиск DDL дочитывает SQL-поток полностью, чтобы не
   обрывать распаковщик через SIGPIPE.
2. Cron-фильтр переведён на `tolower()`, совместимый с mawk и POSIX awk.
3. Конфигурационный блок оставлен в одном месте внутри runner.
4. Неподдержанный формат или отсутствующий проверочный инструмент дают partial,
   а не ложный вывод о повреждении данных.
5. Доверенный checksum сравнивается только с DUMP_FILE; прочие backup-файлы не
   получают ложный mismatch. Если DUMP_FILE вне AUDIT_ROOTS, он проверяется отдельно.
6. SHA-256 нормализуется к нижнему регистру; несовпадение доверенного checksum
   корректно меняет общий статус на failed.
7. Убраны изменения глобального статуса из функций, вызываемых через
   command substitution; `CHECKSUM_STATUS` передаётся в текущем shell.
8. Подтверждённо повреждённый архив и ненулевой результат mysqlbinlog-проверки дают failed.
9. Runner возвращает код процесса: 0 для complete, 2 для partial, 1 для failed.
10. Уточнена проверка обоих кодов pipeline при обходе backup-каталога.

## Чек-лист

- [ ] AUDIT_ROOTS задан массивом и проверяет пути с пробелами.
- [ ] DUMP_FILE и BINLOG_FILE проверяются до чтения.
- [ ] Keyed hash не выводится и не сохраняется.
- [ ] SQL-статусы present, missing, unreadable и unsupported различаются.
- [ ] CREATE TABLE, IF NOT EXISTS, quoted и unquoted имена проверены.
- [ ] Проверены sql, gzip, XZ и Zstandard.
- [ ] find и оба этапа его pipeline фиксируются.
- [ ] SQL-поток читается до конца без grep -m1/SIGPIPE.
- [ ] Ошибки compare_expected_checksum меняют статус основного shell.
- [ ] Несовпадение trusted checksum для DUMP_FILE приводит к failed.
- [ ] Один trusted checksum не сравнивается со всеми файлами в каталоге.
- [ ] DUMP_FILE вне AUDIT_ROOTS также проверяется.
- [ ] Заглавный и строчный SHA-256 сравниваются одинаково.
- [ ] Конфигурационный блок существует только в одном месте.
- [ ] Cron-фильтр проверен с POSIX-совместимым awk/mawk.
- [ ] Выводится complete, partial или failed.
- [ ] Код завершения соответствует итоговому статусу (0/2/1).
- [ ] Проверены текущий пользователь и root cron.
- [ ] Каждый crontab читается один раз, строки не выводятся.
- [ ] Комментарии и Environment исключены.
- [ ] Все timers перечислены без unit-файлов и Environment.
- [ ] Наличие backup-инструментов проверено без вывода путей.
- [ ] Restic/Borg-кандидаты не считаются доказательством off-host хранения.
- [ ] SHA-256 и trusted checksum разделены.
- [ ] Время файлов в UTC.
- [ ] IO-нагрузка архивных проверок учтена.
- [ ] stdout и stderr не содержат исходных путей.
- [ ] bash -n и ShellCheck выполнены в изолированном Linux.
- [ ] Production, VPS, backup, restore и PITR не использовались.
