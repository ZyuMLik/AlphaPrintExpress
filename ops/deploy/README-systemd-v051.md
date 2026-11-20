# APE Deploy 0.5.1 — исправление лабораторного запуска через systemd

В 0.5 исходная Java падала с `Access denied for user 'ape_v2_app'@'172.17.0.1'` до HTTP-проверки. Поскольку предыдущая версия 0.4.2 подключалась к той же тестовой MySQL с теми же реквизитами, наиболее вероятная причина — передача строки пароля через `EnvironmentFile` systemd. Это гипотеза, а не доказанный конкретный символ/случай разбора.

0.5.1 передаёт настройки через отдельный защищённый JSON (`0600`) и запускает Java через Python-загрузчик под непривилегированным пользователем лаборатории. Загрузчик сразу делает `execve()` и никогда не печатает значения настроек. Нет `EnvironmentFile` и нет передачи пароля в аргументах команды. Путь к тестовой базе строго задан `127.0.0.1:13309/ape_v2_dev`; Hibernate `validate`, SQL-init `never`, Flyway disabled. Сервер APE 1.5.0 запускается на 18089 через **только временную** `ape-deploy-lab-v051.service` в /run/systemd/system. Независимые рабочие APE на 8088/8089 и production VPS не затрагиваются.

## Проверка на LOCAL Linux VM

```bash
cd ~/Projects/AlphaPrintExpress
unzip -n /media/sf_VM-Exchange/WorkingGPT/APE.it/ape-deploy-v0.5.1-systemd-fix.zip -d ops/deploy/
bash ops/deploy/run-ape-deploy-systemd-v051.sh
```

Ожидаемый успех: `SYSTEMD BASELINE HEALTH: PASS`, `SYSTEMD CANDIDATE SWITCH: PASS`, `SYSTEMD FAULT DETECTED: PASS`, `SYSTEMD ROLLBACK HTTP: PASS`, `ALL ISOLATED SYSTEMD LAB TESTS: PASS`, `SYSTEMD LAB UNIT AND TEMP FILES: CLEANED`.

**Важно:** реальный запуск с MySQL пользователя автор не выполнял, проверены синтаксис/структура. `sudo` требуется только для создания и удаления локальной временной службы. Не использовать на VPS. Не запускать повторно, если предыдущий запуск завершился по SIGKILL и оставил службу; сначала проверить `/run/systemd/system/ape-deploy-lab-v051.service` и `systemctl status`.

Работа с production требует отдельных гарантий: фазовый журнал, crash-recovery, single-writer, immutable release, строгий preflight/schema compatibility, HTTP/HTTPS smoke, idempotent rollback and audit.
