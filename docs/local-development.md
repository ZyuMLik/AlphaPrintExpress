# Локальная разработка AlphaPrintExpress

Инструкция для стабильной версии `v1.5.2` (Java 17, Spring Boot 3.5.16, Maven Wrapper 3.9.5). Все действия предназначены только для отдельной локальной среды. Не используйте рабочую MySQL, production-конфигурацию или реальные данные пользователей.

> Статус: порядок подготовки составлен по исходникам, тестовой схеме и документации миграций v1.5.2. Полный запуск с чистой установки по этой инструкции пока не подтверждён.

## 1. Подготовка окружения

Установите Git, JDK 17, локальную MySQL 8.x и клиент `mysql`. Проверьте `java -version` и `javac -version`. Maven Wrapper уже находится в репозитории и при первом запуске скачивает необходимые компоненты.

```bash
git clone https://github.com/ZyuMLik/AlphaPrintExpress.git
cd AlphaPrintExpress
git checkout v1.5.2
```

## 2. Локальная база данных

На отдельном локальном сервере MySQL создайте **новую пустую** БД и пользователя. В примере `YOUR_LOCAL_DB_PASSWORD` — заменяемый placeholder, а не готовый пароль.

```sql
CREATE DATABASE ape_local CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'ape_local'@'localhost' IDENTIFIED BY 'YOUR_LOCAL_DB_PASSWORD';
GRANT ALL PRIVILEGES ON ape_local.* TO 'ape_local'@'localhost';
```

В исходниках есть синтетическая схема из 11 таблиц: `src/test/resources/mysql-it/papers-full-ape-legacy.sql`. Она содержит тестовые записи, а не production-дамп. Это лабораторная схема, предшествующая миграциям Papers v2. Используйте её только для новой изолированной базы.

Откройте клиент из корня проекта (пароль вводится по запросу):

```bash
mysql --host=localhost --user=ape_local --password ape_local
```

В интерактивном клиенте сначала проверьте целевую БД, затем загрузите файл:

```sql
SELECT DATABASE();
SOURCE src/test/resources/mysql-it/papers-full-ape-legacy.sql;
SHOW TABLES;
```

Не выполняйте `SOURCE`, если подключение не соответствует вашей новой локальной базе. Закройте клиент командой `exit`.

## 3. Миграции Papers v2

В версии 1.5.2 Flyway запускается отдельно через Maven-профиль `papers-schema-migrations` (Flyway 10.22.0). Обычный запуск Spring Boot не заменяет этот шаг. Миграции V1–V3 рассчитаны на исходную схему из предыдущего раздела.

Создайте приватный конфигурационный файл **вне репозитория**, доступный только вашему пользователю (на Linux — права 0600; на Windows — ограниченный ACL). Укажите локальные параметры:

```properties
flyway.url=jdbc:mysql://localhost:3306/ape_local
flyway.user=ape_local
flyway.password=YOUR_LOCAL_DB_PASSWORD
```

В Linux выполните команды ниже, заменив путь на фактический абсолютный путь к файлу. Сначала изучите `info` и убедитесь, что выбрана локальная БД и схема находится в исходном состоянии. `baseline` выполняется один раз для новой лабораторной схемы без истории миграций; для уже мигрированной БД повторять его не нужно.

```bash
bash ./mvnw -Ppapers-schema-migrations -Dflyway.configFiles=/path/to/private.conf flyway:info
bash ./mvnw -Ppapers-schema-migrations -Dflyway.configFiles=/path/to/private.conf flyway:baseline
bash ./mvnw -Ppapers-schema-migrations -Dflyway.configFiles=/path/to/private.conf flyway:migrate
bash ./mvnw -Ppapers-schema-migrations -Dflyway.configFiles=/path/to/private.conf flyway:validate
```

В Windows PowerShell используйте ` .\mvnw.cmd` вместо `bash ./mvnw`, а аргумент с путём передавайте в кавычках, например `"-Dflyway.configFiles=C:/Users/YourName/ape-local.conf"`.

Подробности: [миграции Papers v2 в стабильном теге](https://github.com/ZyuMLik/AlphaPrintExpress/blob/v1.5.2/docs/design/papers-stage-3b-migrations.md).

## 4. Конфигурация и запуск

Передавайте настройки через окружение процесса. `.env.example` — шаблон; Spring Boot не загружает `.env` автоматически. Обязателен собственный локальный `APE_REMEMBER_ME_KEY`. Для него используйте случайное значение, не используемое в production.

### Linux (Bash)

```bash
export SPRING_PROFILES_ACTIVE=local
export SPRING_DATASOURCE_URL='jdbc:mysql://localhost:3306/ape_local?serverTimezone=UTC'
export SPRING_DATASOURCE_USERNAME=ape_local
read -r -s -p 'Local MySQL password: ' SPRING_DATASOURCE_PASSWORD; echo
export SPRING_DATASOURCE_PASSWORD
export APE_REMEMBER_ME_KEY="$(openssl rand -hex 32)"
export SPRING_JPA_HIBERNATE_DDL_AUTO=validate
export SERVER_ADDRESS=127.0.0.1
export SERVER_PORT=8088
bash ./mvnw spring-boot:run
```

### Windows (PowerShell)

```powershell
$env:SPRING_PROFILES_ACTIVE = 'local'
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://localhost:3306/ape_local?serverTimezone=UTC'
$env:SPRING_DATASOURCE_USERNAME = 'ape_local'
$env:SPRING_DATASOURCE_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'Local MySQL password' -AsSecureString)).Password
$env:APE_REMEMBER_ME_KEY = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'validate'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:SERVER_PORT = '8088'
.\mvnw.cmd spring-boot:run
```

Откройте <http://localhost:8088>. Если проверка схемы не проходит, изучите ошибку и уточните совместимость тестовой схемы; не переключайте автоматически Hibernate на `create` или `update`. Не используйте тестовые аккаунты в общедоступном окружении. При повторном создании локального ключа старые remember-me cookies могут стать недействительными.

## 5. Сборка и тестирование

Сборка без запуска тестов:

```bash
bash ./mvnw -DskipTests package
```

Windows: `.\mvnw.cmd -DskipTests package`.

В проекте есть JUnit, Spring Boot Test и отдельный профиль `mysql-it` для интеграционных проверок. Используйте только изолированное окружение, заранее проверив отсутствие production-параметров и необходимые зависимости тестов (в том числе Docker для Testcontainers). Не запускайте тесты на рабочей БД.

Не коммитьте локальные секреты, конфигурационные файлы с паролями, реальные выгрузки и логи. См. [AGENTS.md в стабильном теге](https://github.com/ZyuMLik/AlphaPrintExpress/blob/v1.5.2/AGENTS.md).
