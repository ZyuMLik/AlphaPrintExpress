# APE Deploy Lite 1.3.6 · лаборатория Ubuntu 18.04

Только отдельная Ubuntu 18.04, systemd 237, сеть host-only. Служба ape-deploy-lite-lab13.service, HTTP 127.0.0.1:18089, синтетическая MySQL 127.0.0.1:13309/ape_lite_lab13. Алиас ape-lite-lab13 с заранее подтверждённым SSH host key ведёт на отдельную VM. Все команды установки и запуска выполняет оператор после согласования.

## Входы для отдельной VM

- Java 17, Bash 4.4, Python 3.6+, mysql-клиент, curl, unzip, flock, runuser и iproute2. Синтетическая MySQL должна быть подготовлена отдельным unit `ape-lite-lab13-mysql.service`, с единственным слушателем `127.0.0.1:13309`. Lab-APE требует этот unit и запускается после него. `mysql-ready` дополнительно ждёт фактической доступности SQL с проверкой идентичности и прав, поскольку состояние active не гарантирует готовности БД. В readiness и непосредственно при запуске Java проверяется точное привязывание порта через `ss`.
- Для аудита требуется Flyway CLI **10.22.0** в `/opt/ape-lite-lab13-toolchain` и MySQL Connector/J **8.3.0** в `drivers/mysql-connector-j-8.3.0.jar` внутри него. Ожидаемый SHA-256 JDBC JAR — `94e7fa815370cdcefed915db7f53f88445fac110f8c3818392b992ec9ee6d295`. CLI запускается от аудитора с явно заданным классом `com.mysql.cj.jdbc.Driver`. Toolchain не устанавливается из архива Lite.
- Готовые учётки ape-lab13-svc и ape-lab13-op и отдельная группа ape-lab13-audit для аудита миграций. Исполняемые лабораторные Spring Boot JAR A, B и неисправный кандидат, с обычным Manifest и ресурсами Papers v2. Для допуска используются реальные бизнес-операции и отдельный клон синтетических данных.
- В /etc/ape-lite-lab13/ администратор готовит mysql.cnf, mysql.identity.tsv, mysql.grants.tsv и mysql.runtime-tables.txt. Независимый server.env удалён из unit. mysql.cnf содержит только секцию [client], затем user= и password= в указанном порядке, без кавычек; допустимые символы проверяются helper. Адрес 127.0.0.1, порт 13309 и схема ape_lite_lab13 заданы в helper. В mysql.identity.tsv одна строка: @@version, @@server_uuid, @@port, DATABASE(), CURRENT_USER(), маркер из lab_identity(id=1), утверждённый заранее. mysql.grants.tsv содержит точный вывод SHOW GRANTS из подготовленного стенда, отсортированный с LC_ALL=C. mysql.runtime-tables.txt содержит по одному имени прикладной таблицы на строку, строчные ASCII-буквы, цифры и подчёркивания, без дубликатов и контрольных таблиц.
- Для отчёта Flyway готовятся flyway-A.conf и flyway-B.conf, по три строки в указанном порядке: `flyway.user=…`, `flyway.password=…`, `flyway.locations=filesystem:/etc/ape-lite-lab13/migrations/A` (или `/B` для B). Имя и пароль обязаны совпасть с отдельным `mysql.history.cnf` того же формата, что и `mysql.cnf`. `mysql.history.identity.tsv` закрепляет эту же учётку в полном формате TSV. Все четыре файла проверяются как обычные root:ape-lab13-audit 0640 без симлинков. Перед Flyway и перед чтением истории проверяются идентичность и SHOW GRANTS фактической учётки в одном SQL-сеансе. Допустим только SELECT на точной схеме и глобальный USAGE. CLI, её файлы по умолчанию и SQL проверять по доверенным хешам. Профили с дополнительными настройками отвергаются. Для Flyway проверенный снимок передаётся по stdin через `-configFiles=-`, а пользователь и URL заданы явно. Нужна непустая flyway_schema_history. Конфиги с учётными данными и данные MySQL в архив не входят.
- baseline содержит версию A и SHA-256 через пробел. Формат allowlist прежний: старая версия и SHA, новая версия и SHA, затем no-schema-change rollback-compatible runtime-no-ddl EVIDENCE_SHA256. Привязка отчёта к SQL-деревьям описана ниже. При первом допуске прогон A → B → A → B выполняется на отдельном синтетическом клоне перед выдачей разрешения.

Ready и запуск Java заново читают защищённый mysql.cnf. Каждая проверка использует **один SQL-сеанс** для идентичности и SHOW GRANTS. Runtime требует SELECT, INSERT, UPDATE, DELETE для каждой конкретной прикладной таблицы из списка и только SELECT для lab_identity. Права runtime на flyway_schema_history отсутствуют. Допускается безвредный глобальный USAGE. Отклоняются права на всю схему для runtime, глобальный DML, DDL, лишние таблицы и WITH GRANT OPTION. Для отдельного аудитора сохраняется только SELECT на точной схеме; в MySQL 5.7 её подчёркивания в database-level grant экранируются, ожидаемая область — `` `ape\_lite\_lab13`.* ``. Preflight, readiness, launch и аудиторские SQL-проверки применяют один и тот же предикат loopback. Launcher проверяет credentials из одного снимка файла и передаёт их Spring DataSource и Hikari через окружение. Файлы конфигурации и grants сохранять неизменными на время операции. До допуска проверьте на синтетической копии, что разрешённые прикладные объекты, триггеры и каскады не дают косвенной записи в контрольные таблицы.

Runtime, включая readiness, и аудит требуют, чтобы сервер вернул ровно `5.7.42` в `@@version`. Совпадение с другим значением в подготовленном TSV не даёт допуска. Суффикс версии другого дистрибутива также означает отказ стенда в этой редакции.

Для готовности каждый тестовый JAR отдаёт в /api/papers объект JSON со строкой labRelease из своей версии и объектом labDatabase. Внутри labDatabase ожидаются serverUuid, числовой port, schema, currentUser и marker. JAR получает их запросом **через тот же DataSource**, которым пользуются бизнес-операции. Значения из окружения или статическая заглушка для этого ответа неприменимы. Lite сверяет ответ с ожидаемой версией и mysql.identity.tsv в обоих успешных раундах health-check, в том числе перед committed и после отката. HTTP 200 с чужой версией или идентичностью БД проваливает проверку. Этот контракт относится к лабораторным JAR.

В каждом раунде готовности `/api/paperLogs` должен вернуть `401` либо `302` с допустимым `Location` при **обоих** `Accept: */*` и `Accept: application/json`. HTTP 200 в любом из вариантов блокирует фиксацию `committed` или `rolled-back`. Проверки выполняются без cookies, авторизации и следования редиректам.

## Установка после согласования

На консоли лабораторной VM администратор создаёт приватный staging из root-сессии. Источник — носитель только для чтения. Ожидаемый SHA-256 берётся из утверждённого отчёта или другого независимого канала. Любая ошибка прерывает последовательность. Сначала сверить SHA **копии в staging**, затем распаковать и проверить внутренний манифест.

```bash
set -euo pipefail
umask 077
[[ $(id -u) == 0 ]]
name=ape-deploy-lite-lab13-1.3.6
read -r -p 'Утверждённый SHA-256 архива: ' expected
[[ $expected =~ ^[0-9a-f]{64}$ ]]
stage=$(mktemp -d /root/ape-lite-lab13-stage.XXXXXXXX)
[[ $(stat -c '%u:%g:%a' -- "$stage") == 0:0:700 ]]
install -o root -g root -m 0400 -- "/mnt/ape-lite-ro/$name.tar.gz" "$stage/bundle.tar.gz"
check_archive() {
    printf '%s  bundle.tar.gz\n' "$expected" | (cd "$stage" && sha256sum -c --strict -)
}
check_archive
tar -tzf "$stage/bundle.tar.gz"    # Сверить с утверждённым инвентарём архива.
mkdir -m 0700 "$stage/unpack"
tar --no-same-owner --no-same-permissions -xzf "$stage/bundle.tar.gz" -C "$stage/unpack"
payload=$stage/unpack/$name
[[ -d $payload && ! -L $payload ]]
[[ -z $(find "$payload" ! -type d ! -type f -print) ]]
(cd "$payload" && sha256sum -c --strict SHA256SUMS)
```

Сверить права владельцев, ACL и отсутствие всех целевых файлов, каталогов или симлинков. Не продолжать при любом совпадении. Непосредственно перед первым `install` повторить `check_archive` и `(cd "$payload" && sha256sum -c --strict SHA256SUMS)`. Все команды `install` читают файлы только из `$payload`. Staging заперт для оператора и служебных учёток на всё время установки. Таблица ниже задаёт полный инвентарь установки из архива. Правило sudo публикуется последним, после проверок, приведённых ниже.

| Источник | Назначение | Режим root:root |
|---|---|---|
| ape-deploy-lite-lab13-remote | /usr/local/sbin/ape-deploy-lite-lab13-remote | 0755 |
| ape-lite-lab13-start-guard | /usr/local/sbin/ape-lite-lab13-start-guard | 0755 |
| ape-lite-lab13-db | /usr/local/sbin/ape-lite-lab13-db | 0755 |
| assert-http | /usr/local/sbin/ape-lite-lab13-assert-http | 0755 |
| ape-deploy-lite-lab13.service | /etc/systemd/system/ape-deploy-lite-lab13.service | 0644 |
| guard.conf | /etc/systemd/system/ape-deploy-lite-lab13.service.d/guard.conf | 0644 |
| tmpfiles.conf | /etc/tmpfiles.d/ape-lite-lab13.conf | 0644 |
| sudoers.conf | /etc/sudoers.d/ape-lite-lab13 | 0440 |

Права конфигурации и рабочих файлов на VM:

| Путь | Владелец:группа | Режим | Доступ |
|---|---|---|---|
| /etc/ape-lite-lab13 | root:root | 0755 | Служба и аудитор могут проходить к разрешённым файлам; запись у root |
| /etc/ape-lite-lab13/mysql.cnf, mysql.identity.tsv, mysql.grants.tsv, mysql.runtime-tables.txt | root:ape-lab13-svc | 0640 | Readiness и Java читают; аудитор и SSH-оператор без доступа |
| /etc/ape-lite-lab13/mysql.history.cnf, mysql.history.identity.tsv, flyway-A.conf, flyway-B.conf | root:ape-lab13-audit | 0640 | Только root и аудитор миграций читают |
| /etc/ape-lite-lab13/flyway-toolchain.sha256 | root:ape-lab13-audit | 0640 | Доверенный инвентарь SHA-256 всех файлов установленного Flyway, включая launcher и JDBC |
| Каталоги и SQL-файлы A/B из Flyway-профилей | root:ape-lab13-audit | 0750 / 0640 | Только root пишет, аудитор читает |
| /etc/ape-lite-lab13/sql-A.manifest, sql-B.manifest | root:ape-lab13-audit | 0640 | Утверждённые манифесты обоих SQL-деревьев |
| /etc/ape-lite-lab13/pair-evidence; файлы EVIDENCE_SHA256.txt внутри | root:root | 0700; 0600 | Только root и привилегированный исполнитель |
| /etc/ape-lite-lab13/baseline, deploy-lite.allowlist, deploy-lite.allowlist.lock | root:root | 0600 | Только root и вызванный через sudo исполнитель |
| /opt/ape-lite-lab13 и releases | root:root | 0755 | Служба может читать JAR; публикация только от root |
| /opt/ape-lite-lab13/releases/ape-X.Y.Z.jar | root:root | 0444 | Только чтение |
| /opt/ape-lite-lab13/.deploy-lite; operation и lock внутри | root:root | 0700; 0600 | Закрыто от службы, аудитора и SSH-оператора |
| /run/ape-lite-lab13; permit, receipt, arm и paused внутри | root:root | 0700; 0600 | Только root |
| /opt/ape-lite-lab13-toolchain и его содержимое | root:root | Каталоги и launcher 0755, прочие файлы без записи группы и остальных | Аудитор читает, запись у root |

Выделенная первичная группа ape-lab13-svc принадлежит служебной учётке. SSH-оператор не входит ни в ape-lab13-svc, ни в ape-lab13-audit. Служебная учётка не входит в группу аудита. Оператор использует только ограниченный sudoers для лабораторного исполнителя. Права доступа к SQL-профилям не заменяют ограничений самой MySQL-учётки.

Использовать install -o root -g root -m MODE SOURCE DEST из консоли VM. Создать root-owned /opt/ape-lite-lab13, releases и /etc/ape-lite-lab13 с 0755, .deploy-lite с 0700. Установить A как releases/ape-X.Y.Z.jar с 0444 и связать с ape.jar. Создать .deploy-lite/lock, .deploy-lite/operation, baseline, deploy-lite.allowlist и deploy-lite.allowlist.lock как root:root 0600. Запись idle с переводом строки допустима только при новой установке. Доступ оператора публикуется последним. Проверить:

    sudo systemd-tmpfiles --create /etc/tmpfiles.d/ape-lite-lab13.conf
    sudo stat -c '%u:%g:%a' /run/ape-lite-lab13
    sudo -u ape-lab13-svc test ! -w /run/ape-lite-lab13
    sudo systemd-analyze verify /etc/systemd/system/ape-deploy-lite-lab13.service
    sudo systemctl daemon-reload
    visudo -cf "$payload/sudoers.conf"
    [[ ! -e /etc/sudoers.d/ape-lite-lab13 && ! -L /etc/sudoers.d/ape-lite-lab13 ]]
    install -o root -g root -m 0440 -- "$payload/sudoers.conf" /etc/sudoers.d/ape-lite-lab13
    visudo -c
    sudo -l -U ape-lab13-op

Ожидается 0:0:700 и unit disabled/inactive. После reboot каталог создаёт systemd-tmpfiles-setup.service до старта unit. ReadWritePaths предоставляет доступ к существующему каталогу. Guard и исполнитель отклоняют отсутствующий каталог, симлинк и неправильный режим.

До публикации sudoers сверить `systemctl cat ape-lite-lab13-mysql.service`, доступность синтетического экземпляра и `systemctl show ape-deploy-lite-lab13.service -p After -p Requires` после `daemon-reload`. После reboot в журнале проверяются порядок запуска DB unit, успешный SQL readiness и только затем старт Java. Назначать на это имя рабочую службу MySQL запрещено.

### Фиксация пакета Flyway

До первого аудита подготовить неизменяемую копию [Flyway CLI 10.22.0 Linux x64 из Maven Central](https://repo.maven.apache.org/maven2/org/flywaydb/flyway-commandline/10.22.0/flyway-commandline-10.22.0-linux-x64.tar.gz). Контрольные суммы сняты с опубликованных артефактов.

| Артефакт | SHA-256 |
|---|---|
| Flyway CLI 10.22.0 Linux x64, исходный tar.gz | `638df407be107e6b89318ec1b020f60e96290db64981e7308a0d9b674c7f2918` |
| `flyway`, launcher из архива | `c2fdb7443604dfe4b960433d9d027c961b96a12feb4d331c08886452379e59e3` |
| `lib/flyway/flyway-commandline-10.22.0.jar` | `21262c97032c9c036e288daa8004b50bb8509a458021656d9193c4c35744a9c5` |
| [MySQL Connector/J 8.3.0](https://repo.maven.apache.org/maven2/com/mysql/mysql-connector-j/8.3.0/mysql-connector-j-8.3.0.jar) | `94e7fa815370cdcefed915db7f53f88445fac110f8c3818392b992ec9ee6d295` |

Сверить исходный tar.gz до распаковки. Проверить штатный launcher и конфигурацию по умолчанию, включить в доверенный инвентарь весь установленный набор файлов, включая его библиотеки. В дереве допускаются обычные файлы и каталоги без симлинков; все элементы root:root. Установить только один MySQL Connector/J с указанным выше SHA-256. Из проверенного дерева на staging сформировать манифест, передать его на повторный аудит и установить только после утверждения:

```bash
cd /root/ПРОВЕРЕННОЕ-ДЕРЕВО-FLYWAY
find . -type f -printf '%P\0' | LC_ALL=C sort -z | xargs -0 sha256sum -- > /root/flyway-toolchain.sha256
sha256sum -c --strict /root/flyway-toolchain.sha256
```

Манифест устанавливается как `/etc/ape-lite-lab13/flyway-toolchain.sha256`. Доверенный манифест создаётся из проверенного пакета, прежде чем исполнять его. При обнаруженном дрейфе установленной копии манифест сохраняют для расследования. Helper проверяет полноту набора файлов, SHA-256 каждого файла, закреплённые SHA-256 launcher, CLI JAR и JDBC отдельно, затем запускает `flyway -v`. Без утверждённого манифеста история и Flyway-проверка недоступны. SQL каждого профиля расположен строго под `/etc/ape-lite-lab13/migrations/A` или `B`. Все каталоги в этих деревьях — `root:ape-lab13-audit 0750`, все SQL-файлы — `root:ape-lab13-audit 0640`. Симлинки и файлы другого типа дают отказ.

Для `info` и `validate` обоих профилей явно передаются `-validateMigrationNaming=true`, `-skipDefaultCallbacks=true` и пустой `-callbacks=`. Допускаются версии `V1__description.sql`, `V1.2__description.sql`, `V1_2__description.sql` и повторяемые `R__description.sql`. Префиксы, разделители и числовая часть проверяются до CLI. Callback, undo и прочие неожиданные файлы отклоняются, в том числе во вложенных каталогах. Параметры поддерживаются [конфигурацией Flyway 10.22.0](https://github.com/flyway/flyway/blob/flyway-10.22.0/flyway-core/src/main/java/org/flywaydb/core/api/configuration/ClassicConfiguration.java).

### Привязка SQL-деревьев к допуску пары

До прогона A → B → A → B сформировать оба манифеста из утверждённых деревьев. В root-сессии сохранить вывод в закрытый staging, используя учётку лабораторного аудитора с группой ape-lab13-audit:

```bash
for profile in A B; do
    sudo -u LAB_AUDITOR /usr/local/sbin/ape-lite-lab13-db sql-manifest "$profile" > "$stage/sql-$profile.manifest"
    install -o root -g ape-lab13-audit -m 0640 -- "$stage/sql-$profile.manifest" "/etc/ape-lite-lab13/sql-$profile.manifest"
done
sha256sum -- /etc/ape-lite-lab13/sql-{A,B}.manifest
```

Манифест начинается с `sql-manifest-v1`; ниже идут отсортированные по относительному пути записи `D путь` и `F SHA256  путь`. Учитываются в том числе пустые вложенные каталоги. История Flyway проверяется только при полном совпадении деревьев с манифестами. При дрейфе не пересоздавайте манифест для действующего допуска.

Первая строка утверждённого отчёта о совместимости пары имеет вид:

```text
sql-manifests-v1 OLD_VERSION OLD_SHA256 NEW_VERSION NEW_SHA256 SQL_A_MANIFEST_SHA256 SQL_B_MANIFEST_SHA256
```

Ниже идут результаты проверки прав, схемы, истории и обратной совместимости данных. SHA-256 **всего** отчёта указывается в allowlist как EVIDENCE_SHA256; отчёт кладётся в `/etc/ape-lite-lab13/pair-evidence/EVIDENCE_SHA256.txt`. Отчёт, манифесты и строка допуска готовятся под блокировкой допуска. Исполнитель проверяет оба JAR в заголовке отчёта, оба закреплённых хеша и оба дерева, в том числе при проверке допуска для recovery. Замена дерева и манифеста не позволяет использовать старый допуск. Допуски 1.3.5 без связанного отчёта формата 1.3.6 отклоняются. Для первого прогона используйте новый лабораторный клон; существующий pending или журнал с другой редакцией допуска сохраняйте для разбора.

## Блокировки

Порядок захвата: операция (FD 9), допуск (FD 8). status и стабильный guard используют shared lock операции; guard дополнительно берёт shared lock допуска. deploy и recover держат exclusive lock операции до завершения. Они держат exclusive lock допуска только во время защищённого перехода. Во время stop и HTTP этот lock свободен. Администратор меняет allowlist атомарно под exclusive lock допуска. Inode файлов блокировок сохраняются. systemctl start вызывается при обеих exclusive-блокировках, его дочернему процессу FD не передаются.

Operation lock создаётся один раз администратором при установке. Отсутствие файла даёт отказ, исполнитель новый inode не создаёт. До записи `pending` и остановки контроллер проверяет каталоги `root:root 0755`, прежний и подготовленный JAR `root:root 0444`, затем **фактически открывает оба JAR от имени `ape-lab13-svc`** и проверяет чтение и проход по обоим каталогам. Публикация сохраняет inode проверенной копии кандидата. Перед остановкой при откате проверяется читабельность прежнего JAR.

Pending guard сверяет живой PID, starttime, UID, редакцию допуска и оба FD. Для FD проверяются устройство, inode и exclusive FLOCK в `/proc/PID/fdinfo/N`. За один старт `prepare` атомарно перемещает `permit` в `receipt`, `mysql-ready` выполняет SQL, затем `verify` повторяет проверки и погашает `receipt` до `ExecStart`. При SIGKILL в интервале между guard и завершением MySQL-проверки Java не запускается даже при сохранённом допуске. При отозванном допуске `recover` также отказывает. Журнал остаётся `pending`. Только новая операция `recover` с действующим исходным допуском может выдать новое разрешение. После положительного `verify` systemd уже имеет разрешённую попытку запуска; поздние отзыв или остановка контроллера требуют `status` и разбора. Строка ядра может не содержать PID контроллера: используется владение открытым описанием файла. Guard не захватывает блокировки повторно. Видимость fdinfo проверяется в sandbox Bionic.

## Порядок испытаний

1. С отключённым автозапуском выполнить sudo -u ape-lab13-svc /usr/local/sbin/ape-lite-lab13-db preflight, затем ручной start и sudo /usr/local/sbin/ape-lite-lab13-assert-http ВЕРСИЯ_A. Assertion HTTP и принадлежности процесса запускает администратор. Параллельно запустить клиентский status и ручной start. В реальном тесте зафиксировать пересечение по shared lock в /proc/locks. Guard должен разрешить запуск; status во время загрузки может вернуть 4. Проверить права sudo, бинарную передачу и конкурентный deploy с кодом 75.
2. Включить автозапуск лабораторного unit. На отдельных снимках проверить idle, committed, rolled-back, pending и отзыв допуска. Для воспроизводимой точки администратор записывает after-pending, after-stop, after-switch или after-candidate-health в /run/ape-lite-lab13/arm с режимом 0600. Дождаться файла paused с точкой и PID. Из независимой консоли выполнить reboot, TERM или KILL. После reboot каталог должен быть root:root 0700 и без permit, guard блокирует pending. Проверить журнал, ссылку, отсутствие заданий и assert-http stopped. При действующем допуске recover восстанавливает A, повторный recover не меняет PID. При отзыве сохранить материалы и проверить код 4.
3. **Отказ MySQL после guard.** На отдельном клоне с pending временно изолировать сеть только лабораторного unit согласованным drop-in с PrivateNetwork=yes. После daemon-reload выполнить recover. Guard подтверждает разрешение, mysql-ready отказывает. Ожидаются pending, отсутствие permit, MainPID=0 и assert-http stopped. Снять только временный drop-in и повторить daemon-reload. Новый recover выдаёт новое разрешение и возвращает rolled-back, A, успешный HTTP. Проверка MySQL выполняется под UID службы. Для положительного сценария задержки готовности Java должна появиться только после успешного SQL readiness. MySQL и её конфигурация сохраняются.
4. Под подготовленным непривилегированным пользователем выполнить /usr/local/sbin/ape-lite-lab13-db history и сохранить возвращённый SHA-256 как HISTORY. После запуска A, B, A и B выполнять /usr/local/sbin/ape-lite-lab13-db compare-history "$HISTORY". Каждый вызов выполняет info и validate для обоих профилей и сверяет снимок строк flyway_schema_history. Любое неподдержанное состояние, неприменённая миграция, провал validate, пустая или изменившаяся история дают отказ. На том же клоне проверить реальную запись B → чтение и запись A → чтение B, сохранение ID, значений, связей и схемы. Ошибка оставляет пару без допуска.

### SIGKILL после prepare и до завершения mysql-ready

На отдельном лабораторном клоне для управляемого окна создать временный drop-in `95-delay-readiness.conf` под лабораторным unit. Остановить автозапуск, сверить существующие drop-in, затем использовать только для этого испытания:

```ini
[Service]
ExecStartPre=
ExecStartPre=!/usr/local/sbin/ape-lite-lab13-start-guard prepare
ExecStartPre=/bin/bash -c 'sleep 15; exec /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C HOME=/nonexistent /usr/local/sbin/ape-lite-lab13-db ready'
ExecStartPre=!/usr/local/sbin/ape-lite-lab13-start-guard verify
```

После daemon-reload запустить recover из заранее подготовленного pending. Из независимой консоли дождаться `APE lab guard prepare authorized start` и файла `receipt`. Взять PID контроллера из receipt и сверить его с фактически выполняемым лабораторным исполнителем, затем отправить SIGKILL этому PID. В одном прогоне сохранить допуск. В другом отозвать его под exclusive `flock` до завершения задержки. В обоих случаях дождаться успешного `APE lab MySQL ready` и последующего отказа `verify`. Проверить `pending`, `MainPID=0` и `assert-http stopped`. При отозванном допуске новая команда recover должна вернуть 4. После подтверждения результатов удалить только добавленный drop-in, выполнить daemon-reload. При действующем допуске новая команда recover получает свежий permit и восстанавливает A. С отозванным допуском сохранить стенд для разбора.

## Очистка

При pending, отозванном допуске, потере журнала или неопределённом состоянии запрещено удалять файлы или клон. Для подтверждённого состояния закрыть операторский доступ, сверить журнал, хеши и допуск под обеими блокировками; сохранить результаты. Затем остановить и отключить лабораторный unit и сверить состояние без HTTP. PID 0, пустая cgroup, свободный порт, заданий нет. Удалять только утверждённый инвентарь прогона. Блокировки удаляются последними при отсутствии пользователей и ожидающих процессов. Существующие стенды и MySQL сохраняются.

## Граница проверки

Локальные тесты используют настоящий procfs и flock. Jobs systemd, SQL, Flyway и HTTP проходят отдельную проверку на согласованной VM с реальной БД и тестовыми JAR. Команды для управления лабораторной службой не запускались при сборке.
