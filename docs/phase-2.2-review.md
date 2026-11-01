# APE — этап 2.2: P1, обход DataSource через Hibernate/JPA

**Вердикт: READY FOR FINAL AUDIT.** Готовность относится к повторному независимому аудиту. Полный Maven lifecycle verify не запускался; разрешение на него не получено.

Проверено 01.11.2026, Asia/Novosibirsk. Ветка developmentGPT, HEAD 8201f8f1899d369e7472fd0e7481ad3e9caec2be. Незакоммиченные изменения сохранены. Производственный код, POM, SQL UNIQUE и прежние конкурентные/lifecycle-сценарии в этом задании не менялись. Стартовые SHA-256: target/phase22-hibernate-start.json; предыдущий отчёт: target/phase22-archive-before-hibernate-review.md.

## Причина и независимое подтверждение обхода

Проверена цепочка Spring Boot **3.2.3** → Spring ORM **6.1.4** → Hibernate **6.4.4.Final**: исходники соответствующих тегов и bytecode используемых JAR.

1. Boot JpaBaseConfiguration.entityManagerFactory() передаёт в EntityManagerFactoryBuilder DataSource и vendor properties. Builder объединяет JpaProperties.getProperties() (spring.jpa.properties.*) с vendor properties и результатами HibernatePropertiesCustomizer.
2. LocalContainerEntityManagerFactoryBean.afterPropertiesSet() формирует PersistenceUnitInfo. AbstractEntityManagerFactoryBean.afterPropertiesSet() дополняет карту настройками JpaVendorAdapter. Затем вызывается PersistenceProvider.createContainerEntityManagerFactory(unit, finalMap).
3. Hibernate EntityManagerFactoryBuilderImpl.normalizeDataAccess() сначала рассматривает DataSource из integration settings: hibernate.connection.datasource, Jakarta/legacy JTA и non-JTA. Далее integration URL: hibernate.connection.url, jakarta.persistence.jdbc.url, javax.persistence.jdbc.url. **Они рассматриваются раньше DataSource из PersistenceUnitInfo**, где находится штатный Spring DataSource.
4. applyJdbcSettings() нормализует JDBC-настройки. ConnectionProviderInitiator может выбрать DriverManager вместо Spring DataSource. Отдельно Hibernate объединяет глобальные Environment.getProperties() (JVM/hibernate.properties), свойства persistence unit и при необходимости cfg XML.

Не каждая перечисленная настройка сама по себе обходит DataSource в этой версии. В ConnectionProviderInitiator уже выбранный DATASOURCE имеет приоритет над explicit ConnectionProvider и пулами. Последние запрещены как альтернативные пути конфигурации; не утверждается, что каждый из них в одиночку перебивает штатный PUI DataSource.

Обход URL **воспроизведён на реальном Hibernate** тестом realHibernateUrlBypassIsReproducedWithoutNetworkOrDdl. Без нового guard Hibernate выбрал integration URL, вызвал синтетический JDBC Driver и не вызвал PUI DataSource. Оба источника этого контроля — не открывающие сокеты tripwire; URL jdbc:ape-forbidden://127.0.0.1:1/never_connect, DDL явно none. Ошибка от синтетического драйвера ожидаема и проверена. Это отдельный контроль причины обхода, не отрицательный запуск защиты и не внешнее подключение.

Первичные источники:

- [Boot JpaBaseConfiguration 3.2.3](https://github.com/spring-projects/spring-boot/blob/v3.2.3/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/orm/jpa/JpaBaseConfiguration.java)
- [Spring ORM LocalContainerEntityManagerFactoryBean 6.1.4](https://github.com/spring-projects/spring-framework/blob/v6.1.4/spring-orm/src/main/java/org/springframework/orm/jpa/LocalContainerEntityManagerFactoryBean.java), [AbstractEntityManagerFactoryBean](https://github.com/spring-projects/spring-framework/blob/v6.1.4/spring-orm/src/main/java/org/springframework/orm/jpa/AbstractEntityManagerFactoryBean.java)
- [Hibernate EntityManagerFactoryBuilderImpl 6.4.4](https://github.com/hibernate/hibernate-orm/blob/6.4.4/hibernate-core/src/main/java/org/hibernate/jpa/boot/internal/EntityManagerFactoryBuilderImpl.java), [ConnectionProviderInitiator](https://github.com/hibernate/hibernate-orm/blob/6.4.4/hibernate-core/src/main/java/org/hibernate/engine/jdbc/connections/internal/ConnectionProviderInitiator.java), [Environment](https://github.com/hibernate/hibernate-orm/blob/6.4.4/hibernate-core/src/main/java/org/hibernate/cfg/Environment.java)

Загруженные исходники: target/phase22-hibernate-sources/. Они не содержат конфигурацию приложения или credentials.

## Исправление и порядок срабатывания

Новый **test-only MySqlHibernateGuard** установлен как BeanPostProcessor изолированного IT-контекста. До init FactoryBean он проверяет Environment и устанавливает проверяющий PersistenceProvider поверх штатного SpringHibernateJpaPersistenceProvider. Произвольный PersistenceProvider не допускается.

Wrapper проверяет параметры **после окончательного добавления vendor properties Spring ORM, но до вызова настоящего Hibernate provider**:

- повторно проверяет Environment;
- проверяет всю финальную integration map, включая программные изменения;
- отдельно проверяет свойства PersistenceUnitInfo;
- требует в PUI non-JTA DataSource **тот же объект** MySqlDataSourceGuard, отсутствие JTA DataSource, RESOURCE_LOCAL;
- разрешает только штатный Hibernate persistence provider в PUI.

Положительный список содержит необходимые тесту свойства с точными значениями: create-drop, InnoDB, конкретный import SQL, halt_on_error, штатные naming strategies, handling mode, DisabledScanner и cdi.extensions. Объекты SpringBeanContainer и NoJtaPlatform принимаются только точного класса. Произвольные объекты не преобразуются через toString().

Все остальные свойства отклоняются с MySqlDataSourceGuard.UnsafeDataSourceException, префиксом pre-Hibernate guard и названием источника/ключа без значения. Запрещены URL, credentials, JNDI/DataSource, ConnectionProvider (имя, Class, instance), provider injection, multitenancy provider, пулы любых namespaces, cfg XML и конфигурируемые расширения. Подозрительные свойства не удаляются.

Environment проверяется по именам без разрешения/вывода credentials, включая нормализованную форму переменных окружения. Наличие classpath hibernate.properties запрещается до чтения содержимого Hibernate; проверяются context/application/Hibernate classloaders. Глобальные JVM-ключи и снимок Hibernate Environment проверяются отдельно. Тестовая конфигурация не читает обычные application.properties и локальные секреты.

Прежний MySqlDataSourceGuard сохранён: Docker container ID/image/labels, локальный host, URL, catalog, UUID сервера, MySQL 5.7.42/InnoDB и каждое физическое соединение. Штатный DataSource не заменяется.

В полном прогоне 2: строка 55 MYSQL_IT_PRE_DDL_GUARD_OK, 57 MYSQL_IT_HIBERNATE_SETTINGS_OK, 58 первый HHH000204. Второй HHH000204 относится только к безопасному reproducer с DDL=none.

## Отрицательные bootstrap-проверки

Используется **реальная Boot HibernateJpaAutoConfiguration**, JpaProperties/HibernatePropertiesCustomizer, Spring LocalContainerEntityManagerFactoryBean и vendor merging. Родительский проверенный datasource заимствуется без передачи владения child-контексту. Child не использует SpringApplication/ConfigData и обычный application.properties.

**56 отказов защиты**:

- 23 ключа двумя путями: через Environment и через HibernatePropertiesCustomizer при отсутствии ключа в Environment (46 случаев);
- нормализованный environment key и raw JVM property (2);
- ConnectionProvider instance/Class и DataSource instance (3);
- Jakarta/legacy JDBC URL в PUI properties (2);
- замена non-JTA/JTA DataSource непосредственно в PUI (2);
- URL, добавленный JpaVendorAdapter при окончательном vendor merging (1).

23 ключа: три JDBC URL, hibernate.connection.datasource, provider_class, все четыре Jakarta/legacy JTA/non-JTA ключа, connection_provider.injection_data, multi_tenant_connection_provider, Hikari/c3p0/Proxool/Vibur/Agroal, JNDI, cfgfile, integrator_provider, driver_class, обе schema-generation.connection и неизвестный future_pool.url.

Для **каждого** отказа: root cause именно UnsafeDataSourceException/pre-Hibernate guard; 0 передач настоящему Hibernate provider; native EntityManagerFactory не создан; 0 альтернативных Driver/DataSource/ConnectionProvider вызовов; глобальные MySQL Com_create_table/Com_drop_table не изменились; оба пользователя сохранены со всеми полями/паролями.

Безопасность запусков обеспечена независимо от guard: сразу после проверки, перед делегированием Hibernate, установлен считающий handoff-tripwire. Даже при регрессии guard он остановит запуск до Hibernate/сокетов/DDL. Его исключение **не считается** успешным отказом защиты. Отдельный 57-й положительный контроль с безопасной картой действительно достигает tripwire: handoff=1, finalChecks=1, delegate=0. У остальных final-map/PUI/vendor случаев finalChecks=1, у Environment-отказов — 0. Проверка финальной карты не подменена Environment blacklist.

FactoryBean как объект Spring создаётся; утверждение «до создания EMF» относится к **native EntityManagerFactory**, а не к выделению FactoryBean.

Все 57 параметризованных результатов: target/phase22-hibernate-negative-results.md. XML: target/phase22-hibernate-negative-final.xml и target/phase22-hibernate-it-{1,2}.xml. Connection refused нигде не считается доказательством защиты.

## Итоговые результаты

| Набор | Успешно | Провалы | Ошибки | Пропуски |
|---|---:|---:|---:|---:|
| Адресные новые проверки | 58 | 0 | 0 | 0 |
| Полный SuperAdminMySqlIT, прогон 1 | 73 | 0 | 0 | 0 |
| Полный SuperAdminMySqlIT, прогон 2 | 73 | 0 | 0 | 0 |
| Surefire: все разрешённые регрессионные тесты | 88 | 0 | 0 | 0 |

73 = **все прежние 15**, 56 отказов guard, 1 положительный контроль tripwire, 1 безопасное воспроизведение обхода. Сравнение XML подтвердило все 15 прежних testcase names. Итого **161 разный успешный случай** (73+88); повторные прогоны не увеличивают число.

Результат каждого теста: target/phase22-test-results.md. Ранние диагностические попытки сохранены: negative-1/2 отказали на штатных cdi.extensions и archive.scanner (проверены по bytecode, разрешены точные значения); negative-3 содержал ошибку получения ObjectProvider до refresh child-контекста (исправлена через BeanFactory); negative-4 прошёл 57/57. Это архив, не итоговые прогоны. Ошибки/stack traces безопасного reproducer в финальных логах ожидаемы и не связаны с закрытием ресурсов.

Java **Temurin 17.0.20.1+1**, Maven **3.9.5**, Docker Engine **29.9.2**, Testcontainers **1.19.5**, MySQL **5.7.42**, InnoDB, REPEATABLE-READ. Failsafe API override 1.44 сохранён для старого docker-java. MySQL версия/движок проверены через JDBC.

В прогоне 2 реальные LOCK WAIT/PRIMARY: demote trx 1943 → 1936, delete 1969 → 1963, mixed 1994 → 1987; waiter connection=5, blocker=4. В каждом first COMMITTED / second ROLLED_BACK. UNIQUE users_pk(name) проверен через information_schema.statistics; гонка даёт ровно один SQL 1062/23000, MVC redirect победителя, форму с правильной ошибкой и полный rollback проигравшего. Код этих сценариев сохранён.

В обоих полных прогонах MYSQL_IT_LIFECYCLE_OK: JPA/Hikari закрыты до остановки MySQL, users удалена при работающем сервере, собственные контейнер/тома удалены с Docker NotFound. JVM завершились самостоятельно; ошибок закрытия соединений/схемы нет. Финальный docker ps -a: только исходный hello-world 05d530e69d50; томов нет. Посторонние ресурсы не удалялись.

## Команды воспроизведения

PowerShell из корня репозитория; mvn — локальный Maven 3.9.5 (полный путь ниже). Здесь только адресные goals, полного lifecycle verify нет.

~~~powershell
$env:JAVA_HOME='C:/Users/zyuml/.jdks/temurin-17.0.20.1'
mvn -o -Pmysql-it test-compile
mvn -o -Pmysql-it '-Dit.test=SuperAdminMySqlIT#alternativeHibernateConnectionsFailBeforeBootstrap+realHibernateUrlBypassIsReproducedWithoutNetworkOrDdl' failsafe:integration-test failsafe:verify
mvn -o -Pmysql-it '-Dit.test=SuperAdminMySqlIT' failsafe:integration-test failsafe:verify
# Повторить предыдущую команду для независимого второго контейнера.
mvn -o -Pmysql-it surefire:test
git diff --check
git apply --check --reverse -- target/phase22.diff
~~~

Maven executable: C:/Users/zyuml/.m2/wrapper/dists/apache-maven-3.9.5/4a6bb1045a611b3990fbdcd5d8178ad8/bin/mvn.cmd.

Актуальные логи: target/phase22-hibernate-negative-final.log, target/phase22-hibernate-it-1.log, target/phase22-hibernate-it-2.log, target/phase22-hibernate-regression.log. XML IT-прогонов сохранены отдельно. Git/покрытие patch: target/phase22-final-git-check.txt.

## Изменённые файлы этого задания

1. src/test/java/com/zyumlik/springboot/alphaprintexpress/MySqlHibernateGuard.java — новый guard итоговых параметров.
2. src/test/java/com/zyumlik/springboot/alphaprintexpress/MySqlHibernateBootstrapChecks.java — новый безопасный bootstrap harness, матрица случаев, tripwire и reproducer.
3. src/test/java/com/zyumlik/springboot/alphaprintexpress/SuperAdminMySqlIT.java — регистрация guard и новые проверки DDL/полей.
4. docs/phase-2.2-review.md — актуальный отчёт.

Production-код и pom.xml сверены по SHA-256 со стартом: без изменений. Git staged пуст, HEAD/ветка сохранены. Коммиты, push, merge, reset, clean, deployment и фактический rollback не выполнялись.

Единственный актуальный полный patch **всего этапа** относительно HEAD: target/phase22.diff; target/phase22.diff.sha256 и target/phase22-current-manifest.json содержат SHA-256 и полный перечень **23 файлов** с хешами. Включены tracked и untracked файлы. Проверяются точное покрытие списка Git, git diff --check и обратная применимость с --check без изменения файлов. Старые patch не применялись; архивы перечислены в target/phase22-archives.md.

## Остаточные риски и границы

- Полный Maven lifecycle verify намеренно не выполнялся. Surefire/Failsafe изоляция сохранена побайтно; application.properties не менялся. Решение о полном запуске остаётся владельцу после аудита.
- Hibernate 6.4.4 предупреждает: MySQL 5.7 ниже его поддерживаемого минимума 8.0. Требуемый MySQL 5.7.42 прошёл реальные тесты; обновление production вне задачи.
- Положительный список привязан к этим версиям/IT-конфигурации. Новые зависимости или легитимные JPA properties могут потребовать проверки списка: неизвестное вызывает отказ.
- Граница — конфигурационные переопределения в доверенном тестовом коде/зависимостях. Произвольный вредоносный исполняемый Java-код, самостоятельно открывающий JDBC или меняющий beans после guard, вне этой модели.
- Полный DDL ape_restore_test не предоставлен: воспроизведён согласованный users_pk(name), полное совпадение всех столбцов/collation с production не заявляется. Конкурентные проверки не перебирают все расписания и не являются нагрузочными.
- Нет подключений к production/VPS/реальным внешним БД, чтения реальных секретов или изменений рабочей схемы. DDL только в собственном Testcontainers MySQL. Bootstrap нового MySQL создаёт системные объекты до измерения счётчиков; DDL=0 относится к конкретным отказавшим Spring/JPA bootstrap.

Работа остановлена для независимой проверки Астрой и Зюмликом-Стражем.
