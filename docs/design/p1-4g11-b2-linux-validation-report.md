# P1-4G11-B.2 — Linux Runtime Validation

Дата: 2026-11-16
Ветка: feature/papers-redesign
Базовый коммит: 650b026

## Окружение
- Linux Mint 22.3 Zena
- Bash 5.2.21, ShellCheck 0.9.0
- mawk, gawk, gzip, xz, zstd, tar
- mysqlbinlog 8.0.46
- Только синтетические данные в /tmp/ape-b2.*

## Исправления
- PIPESTATUS обрабатывается через Bash-массив.
- Проверка mysqlbinlog переписана на if/else.
- ShellCheck SC2086, SC2181, SC2015 устранены.
- Код из Markdown совпал с проверенным runner.

## Результаты
| Сценарий | Результат |
|---|---|
| bash -n и ShellCheck | PASS |
| SQL, gzip, xz, zstd | PASS |
| Семь обязательных таблиц | PASS |
| Путь с пробелами | PASS |
| Корректный SHA-256 | match |
| Неверный SHA-256 | failed, exit 1 |
| Повреждённый gzip | failed, exit 1 |
| Несуществующий каталог | partial, exit 2 |
| Отсутствующий дамп | failed, exit 1 |
| Большой SQL (23.4 MiB) | PASS |
| Положительный сценарий | complete, exit 0 |
| Неверный binlog (mysqlbinlog 8.0.46) | failed |
| Утечка пути лаборатории в логах | Не обнаружена |

## Ограничения
- Успешная проверка binlog использовала заглушку.
- Настоящий корректный binlog MySQL 5.7 не проверен.
- Production, VPS и реальные backup не затрагивались.
- Restore, PITR, RPO и RTO не проверялись.
- Проверка логов не гарантирует отсутствия всех утечек.

## Итог
Linux Runtime Validation: PASS с ограничениями.
Production Backup / Restore / PITR: NOT VERIFIED.

Следующий этап: синтетический MySQL 5.7 backup и restore.
