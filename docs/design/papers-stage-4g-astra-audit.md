# Независимый аудит готовности Papers v2 к интеграции

Дата аудита: 13 ноября 2026 года. Ветка: `feature/papers-redesign`. Проверенный HEAD: `9df8462`.

Аудит выполнен по исходникам, документации, миграциям, тестам и локальным артефактам 4Г-4А. Production, `ape_local`, рабочий MySQL, порт 8088 и рабочие credentials не использовались. Код приложения, тесты и миграции не изменялись.

## Решение

**Production Go: NO-GO.** В коде не подтверждён P0-сценарий немедленной доказанной порчи данных: защищённое обновление бумаги, журнал и receipt выполняются в одной транзакции, а дублирование одного ключа защищено первичным ключом. Однако остаются P1-блокеры выпуска:

1. нет доказанного переключения всего контура записи и отсутствия старых писателей;
2. нет приёмки релизного и откатного JAR на согласованной копии фактического склада с независимым восстановлением;
3. read-only preflight не проверяет существенную часть схемы, на которую ссылается релизный план;
4. удаление в защищённом режиме не имеет серверной проверки версии и идемпотентного результата.

Синтетический стенд и локальные тесты показывают работоспособность отдельных сценариев. Они не закрывают эти доказательства для интеграции.

В этом аудите новые миграции, приложение и production-тесты не запускались. Результаты 4Г-2/4Г-3А/4Г-4А приняты как заявленные локальные evidence и перепроверены по исходникам, SQL, preflight JSON и provenance, но не считаются приёмкой фактического склада.

## Что подтверждено кодом

- `PaperWriteService` блокирует существующую строку `PESSIMISTIC_WRITE`, рассчитывает дельту от заблокированного остатка, сохраняет бумагу и журнал в одной транзакции: [PaperWriteService.java:47-110](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/service/PaperWriteService.java#L47-L110), [PaperRepository.java:12-16](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/repository/PaperRepository.java#L12-L16).
- Защищённый PUT резервирует `(actor_id, operation_key)`, выполняет запись и сохраняет HTTP-ответ в том же `REQUIRES_NEW` transaction template. При проигрыше уникального ограничения транзакция откатывается, затем результат читается в свежей транзакции: [PaperEditorService.java:59-92](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/service/PaperEditorService.java#L59-L92), [PaperOperationRepository.java:18-51](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/repository/PaperOperationRepository.java#L18-L51).
- Сам HTTP-ответ физически не может быть частью транзакции БД: процесс может завершиться после commit и до отправки байтов. Текущая модель делает этот случай безопасным только через сохранённый response в receipt и повтор с тем же ключом; это проверено для update, но ещё не существует для delete/create.
- `@Version` присутствует в `Paper`; старый обработчик в текущем процессе также проходит через блокировку и JPA version increment: [Paper.java:15-37](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/model/Paper.java#L15-L37), [PaperWriteService.java:60-99](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/service/PaperWriteService.java#L60-L99).
- Отрицательный остаток защищён от дельты, отличной от нуля: [PaperWriteService.java:123-137](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/service/PaperWriteService.java#L123-L137).
- Режимы имеют безопасное значение по умолчанию `paused`, несовместимые флаги отклоняются при старте, а в `protected` старое изменение блокируется на уровне policy: [PaperWritePolicy.java:16-62](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/config/PaperWritePolicy.java#L16-L62), [papers-stage-4a-write-modes.md:7-28](papers-stage-4a-write-modes.md#L7-L28).
- SecurityConfig требует `ROLE_ADMIN`/`ROLE_SUPER_ADMIN`, CSRF не отключён и старые PUT/POST не объявлены публичными: [SecurityConfig.java:108-150](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/config/SecurityConfig.java#L108-L150). Это не заменяет проверку каждого отказа на изменённой базе.
- Локальный harness миграций создаёт собственный временный datadir, использует `--no-defaults`, loopback и случайный порт, сверяет `server_uuid` перед остановкой и не подключается к существующей схеме: [papers_migrations.py:22-53](../../src/test/mysql/papers_migrations.py#L22-L53), [papers_migrations.py:124-139](../../src/test/mysql/papers_migrations.py#L124-L139). При аварии cleanup может оставить временный каталог, но сам сценарий не содержит удаления внешних схем; это нужно контролировать в CI.

## P0 — не подтверждены

По доступным исходникам и синтетическим протоколам подтверждённого P0 нет. Это не означает, что выпуск разрешён: отсутствие доказательства production-сценария остаётся P1.

## P1 — блокеры выпуска

### P1-1. Нет доказанного глобального ограждения старых писателей

`PaperWritePolicy` действует только внутри одного JVM-процесса. Флаг `legacy-writers-drained` является утверждением оператора и не останавливает другой экземпляр, старый бинарник, прямой адрес балансировщика, фоновой job или SQL-клиент ([PaperWritePolicy.java:16-28](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/config/PaperWritePolicy.java#L16-L28), [papers-stage-4a-write-modes.md:15-17](papers-stage-4a-write-modes.md#L15-L17)). Старый бинарник, запущенный параллельно, не знает о новом режиме и продолжит запись.

Документированный порядок переключения правильный, но локальный код его не доказывает: **закрыть старую запись → дождаться транзакций → проверить схему и отсутствие писателей → включить protected → переключить интерфейс** ([papers-stage-4a-write-modes.md:32-40](papers-stage-4a-write-modes.md#L32-L40)). В протоколе 4Г-4А указано только, что одновременно запускался один JAR; это не является проверкой параллельного старого экземпляра.

**Рекомендация.** Перед production нужен реестр всех писателей, внешний write-fence на балансировщике/маршрутах и прямых адресах, остановка и проверка фоновых задач, drain активных транзакций, затем отказ старого PUT и старого POST с действующими ролями и CSRF. В protected нельзя оставлять старый JAR в режиме записи. При любом неизвестном писателе — `paused` и NO-GO.

### P1-2. Backup и rollback проверены в том же экземпляре MySQL

Артефакт provenance фиксирует MySQL `5.7.42`, но `source_schema` и `restore_schema` имеют один `server_uuid`, один datadir `/var/lib/mysql` и один server port 3306 (локальные файлы `/home/zyumlik/.local/share/ape-4g/rollback-2026-11-13/provenance.txt` и `/home/zyumlik/.local/share/ape-4g/rollback-2026-11-13/restore-preflight.json`). Это проверяет логическое восстановление в другой схеме, но не независимый экземпляр, crash recovery, потерю datadir и PITR/binlog после точки backup.

Исходный план требует отдельные datadir, port, `server_uuid` и credentials ([papers-stage-4g-plan.md:20-30](papers-stage-4g-plan.md#L20-L30)); фактический протокол этого не выполнил. Контрольный файл restore также содержит строки истории Flyway, но не строки receipt, тогда как текст протокола заявляет сохранение двух receipts. Это надо сверить SQL-запросом до подписания акта.

**Рекомендация.** Повторить 4Г-3Б/4Г-4Б на отдельной VM/контейнере MySQL 5.7.42 с собственным datadir, UUID, портом и учётными записями; сохранить SHA backup, UTC point-in-time и binlog position. После нескольких подтверждённых операций восстановить backup/PITR в отдельный экземпляр и доказать сохранность `papers.version`, `paper_logs` и `paper_write_requests`.

### P1-3. Preflight не соответствует собственному release-контракту

План обещает `SHOW CREATE TABLE`, индексы, PK, charset/collation, отсутствие unexpected DDL и проверку checksum ([papers-stage-4g-plan.md:38-60](papers-stage-4g-plan.md#L38-L60)). Реальный скрипт проверяет только наличие минимального набора таблиц, InnoDB, несколько колонок и последовательность версий ([papers_preflight.py:88-134](../../src/test/mysql/papers_preflight.py#L88-L134)).

Конкретные пробелы:

- `--expected-server-uuid` необязателен, а `--expected-server-port` заменяется клиентским портом по умолчанию ([papers_preflight.py:51-61](../../src/test/mysql/papers_preflight.py#L51-L61), [papers_preflight.py:81-85](../../src/test/mysql/papers_preflight.py#L81-L85));
- не проверяются PK/индекс `paper_write_requests`, типы всех receipt-колонок, charset/collation таблиц, `SHOW CREATE`, defaults и ограничения;
- не проверяются фактические checksum Flyway, `installed_by`, timestamp и baseline 0; проверяется лишь список версий `1,2,3` ([papers_preflight.py:125-134](../../src/test/mysql/papers_preflight.py#L125-L134));
- наличие дополнительных таблиц принимается без решения DBA;
- вывод `charset=latin1`/`collation=latin1_swedish_ci` относится к серверу, тогда как синтетические таблицы явно создаются в `utf8mb4_unicode_ci`; скрипт не фиксирует это расхождение.

**Рекомендация.** Сделать ожидаемые identity обязательными и сравнивать нормализованные `SHOW CREATE TABLE`/`information_schema` с подписанным baseline. Проверять receipt PK, индекс, все колонки, таблицы и collation, Flyway checksum и failed rows. Любое расхождение останавливает репетицию.

### P1-4. Удаление не является versioned/idempotent операцией

Обе старые формы вызывают один `delete(id)` без `expectedVersion`, `expectedOfficeId` и `Idempotency-Key` ([PaperController.java:202-216](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/controller/PaperController.java#L202-L216), [PaperWriteService.java:102-110](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/service/PaperWriteService.java#L102-L110)). Браузер повторяет GET перед отправкой, но между последним GET и серверной блокировкой другая операция может изменить метаданные; сервер удалит актуальную строку без 409. Потерянный `204` неотличим от сетевого сбоя, а повтор может вернуть `404` или выполнить другой запрос с тем же ID.

Это прямо отмечено в ограничениях 4В ([papers-stage-4c-operations.md:18-22](papers-stage-4c-operations.md#L18-L22)). Рекомендуемый контракт уже описан, но не реализован: отдельный protected delete с `paperId`, `expectedVersion`, `expectedOfficeId`, UUID `Idempotency-Key`, receipt и журналом в одной транзакции ([papers-stage-4g-plan.md:151-162](papers-stage-4g-plan.md#L151-L162)).

**Рекомендация.** До реализации этого контракта не считать удаление безопасным для protected production. Для нового маршрута: сначала резервировать ключ в той же транзакции, затем `PESSIMISTIC_WRITE`, сравнивать версию и филиал, удалить и записать журнал, сохранить исходный `204`; одинаковый ключ/тело повторяет исходный ответ, другой hash даёт `409 IDEMPOTENCY_KEY_REUSED`, устаревшая версия/филиал дают `409` без удаления.

### P1-5. MySQL 5.7 и Hibernate всё ещё требуют артефактной приёмки

Hibernate 6.4 предупреждает, что штатный MySQL dialect рассчитан на MySQL 8.0+ ([papers-stage-3b-editor-api.md:61-70](papers-stage-3b-editor-api.md#безопасная-локальная-проверка)). Миграции V1–V3 синтетически проходят 5.7.42, но V3 использует `ALGORITHM=COPY, LOCK=SHARED`, а полный JAR и откатный JAR не приняты на независимой копии фактической схемы ([V3__widen_paper_log_text.sql:1-8](../../db/migrations/papers/V3__widen_paper_log_text.sql#L1-L8)).

Отдельно обнаружено расхождение provenance: актуальный файл артефактов называет rollback JAR SHA `e32bc1…`, тогда как раздел плана всё ещё указывает `b827544…` ([papers-stage-4g-plan.md:257-275](papers-stage-4g-plan.md#L257-L275)). Нельзя считать эти значения одним бинарником.

`V3` с `ALGORITHM=COPY, LOCK=SHARED` должен выполняться при закрытой записи, с контролем свободного места и metadata locks. `lock_wait_timeout` не превращает DDL в безопасный online rollout; при ошибке нужно остановиться, сверить `SHOW CREATE TABLE` и Flyway history и не пытаться сузить `TEXT` обратной миграцией.

**Рекомендация.** Собрать оба JAR из зафиксированных commit в чистой копии, подписать commit/SHA/Java/Maven, запустить с `ddl-auto=validate` и `flyway.enabled=false` после миграций. Проверить warning как известное ограничение и не менять dialect или версию MySQL в окно интеграции без новой репетиции.

## P2 — существенные недочёты, не закрывающие отдельный P1

### P2-1. Startup gate проверяет только наличие колонок

`PaperEditorActivation` выполняет два запроса `WHERE 1=0` и не проверяет PK, индексы, engine, `TEXT NULL`, Flyway history или соответствие receipt-таблицы ([PaperEditorActivation.java:10-25](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/config/PaperEditorActivation.java#L10-L25)). Защищённый JVM может стартовать на частично несовместимой схеме, если JPA не обнаружит расхождение первым.

**Рекомендация:** использовать тот же строгий schema contract, что и preflight, либо fail-fast validator с перечислением всех ожидаемых DDL-инвариантов.

### P2-2. Отказы после тайм-аутов и дедлоков безопасны по транзакции, но не имеют полного API-контракта

Общий `PaperWriteErrorHandler` переводит lock timeout/deadlock в `409 PAPER_LOCK_CONFLICT` и недоступность в `503`, что согласуется с rollback на уровне Spring ([PaperWriteErrorHandler.java:51-70](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/controller/PaperWriteErrorHandler.java#L51-L70)). Но `PaperEditorController` не сохраняет специальный receipt для неизвестного результата после отказа; клиент должен повторить точно тот же ключ и тело после проверки. Это правило должно быть частью публичного runbook и тестов для каждого исключения, включая ошибку сериализации ответа и failure после reservation.

**Рекомендация:** явно зафиксировать: неизвестный результат не повторяется новым ключом; повторяется только прежним ключом после чтения receipt; при rollback reservation должна исчезнуть и тот же ключ должен быть повторяем. Добавить отдельные HTTP-тесты, а не только сервисные проверки.

### P2-3. Документация и evidence расходятся

`papers-stage-4g-plan.md` всё ещё ссылается на HEAD `f564e27` в начале документа и на устаревший SHA откатного JAR. Это создаёт риск запуска не того бинарника по релизному runbook. Контроль restore не показывает receipts, хотя текст протокола заявляет их сохранность.

**Рекомендация:** после независимой проверки обновить один provenance-акт и сделать его единственным источником commit/SHA/backup/checksum; старые значения пометить как historical.

### P2-4. Защищённый API закрывает только текущий процесс

В `protected` новый controller условно создаётся только для этого JVM, а SecurityConfig сохраняет старые маршруты с ролями ([PaperEditorController.java:26-30](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/controller/REST/PaperEditorController.java#L26-L30), [SecurityConfig.java:130-143](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/config/SecurityConfig.java#L130-L143)). В текущем процессе policy блокирует старый edit; это не является внешним запретом для старого экземпляра. Операционный write-fence из P1-1 обязателен.

### P2-5. Создание остаётся неидемпотентным

`POST /savePaper?catalogueAction=create` не принимает operation key и может создать две позиции при повторе после потерянного ответа ([PaperController.java:154-178](../../src/main/java/com/zyumlik/springboot/alphaprintexpress/controller/PaperController.java#L154-L178), [papers-stage-4a-write-modes.md:30](papers-stage-4a-write-modes.md#L30)). В текущем контракте это явно разрешённое ограничение, поэтому оно не является скрытой ошибкой protected update, но UI и runbook не должны автоматически повторять create. Идемпотентность создания следует добавлять отдельным контрактом с естественным business key или explicit operation key.

## Предлагаемый порядок реализации

### 4Г-3Б — сначала доказательства стенда и переключения

1. Исправить и принять строгий preflight: обязательные UUID/datadir/port, полные DDL/индексы/charset, receipt PK и Flyway checksum.
2. Получить обезличенный backup фактической копии, зафиксировать SHA, UTC point-in-time и binlog position.
3. Восстановить его в отдельный MySQL 5.7.42 с другим UUID/datadir/port; выполнить V1–V3 и повторный `validate/migrate`.
4. Собрать текущий и rollback JAR из подписанных commit; проверить оба на этой копии с `ddl-auto=validate`.
5. Репетировать write-fence: старые URL, прямой адрес, фоновые writer'ы и автоматический restart. В `paused` доказать отсутствие изменений в `papers`, `paper_logs`, `paper_write_requests`.

### 4Г-4Б — затем безопасное удаление и аварийный runbook

1. Спроектировать отдельный protected delete DTO/route и receipt contract, не меняя старые формы до готовности тестов.
2. Реализовать серверную проверку версии/филиала и idempotency в той же транзакции, включая duplicate-key wait, повтор потерянного ответа и сохранённый 409/204.
3. Добавить конкурентные MySQL-тесты: metadata update vs delete в обоих порядках, два одинаковых delete, reuse ключа с другим телом, stale version/office, row already deleted, timeout/deadlock после reservation.
4. Провести переключение только по порядку из 4А: закрыть старую запись, drain, preflight и writer inventory, `protected`, затем UI.
5. Провести rollback на актуальной схеме через проверенный совместимый JAR; отдельно провести PITR/restore и доказать, что подтверждённые остатки, версии, журнал и receipts не потеряны.

## Что можно делать уже сейчас на отдельном стенде

- усилить read-only preflight и его отрицательные тесты;
- подготовить DTO, схему ответа и тестовый контракт versioned/idempotent delete;
- написать конкурентные тесты удаления и повторов на временной MySQL;
- проверить оба JAR на синтетической схеме 5.7.42 и обновить provenance;
- подготовить внешний writer inventory, runbook drain и матрицу ролей/CSRF.

## Минимальный набор автоматических проверок перед повторным Go

- два одинаковых protected PUT с одним ключом одновременно: одна дельта, одна версия, одна запись журнала и один completed receipt;
- тот же ключ после потери ответа/перезапуска возвращает сохранённый ответ; тот же ключ с другим телом получает `409 IDEMPOTENCY_KEY_REUSED`;
- два разных ключа: независимые stock-only дельты применяются последовательно, а конкурирующие metadata-команды со старой версией получают `409 PAPER_VERSION_CONFLICT`;
- reservation + lock timeout, deadlock, ошибка сериализации, ошибка журнала и исключение после `flush`: все четыре сущности (`papers`, `paper_logs`, reservation и completed receipt) проверяются на commit/rollback;
- удаление: два одинаковых запроса, stale version, stale office, конкурентное metadata update/delete в обоих порядках, повтор после удаления и повтор потерянного `204`;
- старые PUT/POST напрямую по HTTP с действующими ролями и корректным/некорректным CSRF во всех режимах; в protected/paused не меняются остаток, версия, журнал и receipt;
- создание новой бумаги отдельно от изменения существующей, удаление только с `ROLE_SUPER_ADMIN`, публичные GET/HEAD без побочных записей;
- полный preflight negative matrix: другой UUID/datadir/port, неверный charset/индекс/PK, missing V1/V2/V3, failed Flyway row, checksum mismatch, unexpected table и `ddl-auto` не `validate/none`.

## Что требует предварительной репетиции переключения

- закрытие всех старых писателей, включая прямые адреса, фоновые процессы и SQL-клиенты;
- применение V1–V3 на согласованной копии фактического склада;
- включение `protected` в полном контуре и смена MVC-вида;
- аварийный rollback с сохранением актуальной БД и idempotency receipts;
- восстановление backup/PITR в отдельный экземпляр и подтверждение изменений после точки backup.

## Итоговый Go/No-Go

До закрытия P1-1…P1-5: **No-Go для production-интеграции и для одновременной работы legacy/protected писателей**. После закрытия требуется повторная независимая приёмка с нулевыми расхождениями в writer inventory, DDL, backup/restore, receipt и конкурентных сценариях. Только после этого можно включать UI Papers v2.
