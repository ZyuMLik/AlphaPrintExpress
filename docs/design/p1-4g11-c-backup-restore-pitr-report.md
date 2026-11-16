# P1-4G11-C — Backup, Restore & PITR Laboratory

Дата: 2026-11-16
Базовая ветка: feature/papers-redesign
Среда: Linux Mint 22.3, Docker, MySQL 5.7.42

## Изоляция
- Источник: ape-b2-src57
- Восстановление: ape-b2-restore57
- Раздельные Docker volumes, без опубликованных портов
- Только синтетическая база ape_b2_synthetic
- Production и реальные backup не затрагивались

## Проверки
- mysqldump --single-transaction --master-data=2: PASS
- Backup: mysql-bin.000003, position 1736
- Независимый restore: PASS
- Сравнение данных после restore: IDENTICAL
- Binlog с проверкой checksum: PASS
- Диапазон PITR: 1736–2395
- Завершённая транзакция: BEGIN=1, COMMIT=1
- Применение событий на restore: exit 0
- Финальная сверка: IDENTICAL
- Ожидаемые значения в обоих экземплярах: PASS

## Ограничения
- Проверены 3 упрощённые синтетические таблицы.
- Binlog 5.7 прочитан клиентом mysqlbinlog 8.0.46.
- Production backup, restore и PITR не проверялись.
- Повтор UUID в реальном приложении не испытывался.
- RPO и RTO production не измерялись.

## Итог
Synthetic MySQL 5.7 backup, restore, PITR: PASS.
Production recovery readiness: NOT VERIFIED.
