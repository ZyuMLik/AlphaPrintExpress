# Локальная разработка AlphaPrintExpress

Инструкция предназначена для Windows 11 и Ubuntu Linux VM. Используйте отдельную локальную MySQL и никогда не указывайте production-параметры.

## Предварительная проверка

Текущий `pom.xml` требует Java 17 и Spring Boot 3.2.3. Maven Wrapper закреплён на Maven 3.9.5; при первом запуске он скачивает Maven из Maven Central. Приложение слушает порт 8088. `src/main/resources/application.properties` не содержит локальных реквизитов БД: datasource нужно передать через окружение или профиль.

## Windows 11

1. Установите JDK 17 (например, Temurin 17) и MySQL 8.x локально. Не используйте production-сервер.
2. Откройте PowerShell и проверьте Java:

   ```powershell
   java -version
   ```

   Должна отображаться версия 17.x. При необходимости задайте `JAVA_HOME` в настройках Windows и добавьте `%JAVA_HOME%\bin` в `Path`.
3. Создайте локальную БД и пользователя в MySQL-клиенте, например:

   ```sql
   CREATE DATABASE ape_local CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   CREATE USER 'ape_local'@'localhost' IDENTIFIED BY 'replace-with-local-password';
   GRANT ALL PRIVILEGES ON ape_local.* TO 'ape_local'@'localhost';
   FLUSH PRIVILEGES;
   ```

   Пароль выше — только пример; не сохраняйте его в Git.
4. В PowerShell из корня проекта задайте переменные для текущего процесса:

   ```powershell
   $env:SPRING_PROFILES_ACTIVE = 'local'
   $env:SPRING_DATASOURCE_URL = 'jdbc:mysql://localhost:3306/ape_local?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true'
   $env:SPRING_DATASOURCE_USERNAME = 'ape_local'
   $env:SPRING_DATASOURCE_PASSWORD = 'your-local-password'
   $env:SERVER_PORT = '8088'
   ```

5. Запустите:

   ```powershell
   .\mvnw.cmd spring-boot:run
   ```

## Ubuntu Linux VM

1. Установите JDK 17 и MySQL:

   ```bash
   sudo apt update
   sudo apt install openjdk-17-jdk mysql-server
   ```

2. Проверьте Java:

   ```bash
   java -version
   javac -version
   ```

   Обе команды должны показывать 17.x. Если установлено несколько JDK, выберите 17 через `sudo update-alternatives --config java` и `javac`.
3. Создайте отдельную БД и пользователя (`sudo mysql`):

   ```sql
   CREATE DATABASE ape_local CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   CREATE USER 'ape_local'@'localhost' IDENTIFIED BY 'replace-with-local-password';
   GRANT ALL PRIVILEGES ON ape_local.* TO 'ape_local'@'localhost';
   FLUSH PRIVILEGES;
   ```
4. В корне клона исправьте только локальное право выполнения wrapper (оно не сохранено в репозитории):

   ```bash
   chmod +x mvnw
   ```

   Это требуется, потому что сейчас Git mode файла `mvnw` — `100644`.
5. Экспортируйте переменные текущей оболочки:

   ```bash
   export SPRING_PROFILES_ACTIVE=local
   export SPRING_DATASOURCE_URL='jdbc:mysql://localhost:3306/ape_local?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true'
   export SPRING_DATASOURCE_USERNAME=ape_local
   export SPRING_DATASOURCE_PASSWORD='your-local-password'
   export SERVER_PORT=8088
   ```

6. Запустите:

   ```bash
   ./mvnw spring-boot:run
   ```

## Профиль `local` и передача секретов

Включить профиль можно переменной `SPRING_PROFILES_ACTIVE=local` либо аргументом `--spring.profiles.active=local`. При необходимости создайте `src/main/resources/application-local.properties` локально; файл исключён из Git. Spring Boot не загружает `.env` автоматически, поэтому простое наличие `.env` ничего не меняет. Используйте переменные процесса, конфигурацию запуска IDE или секретное хранилище CI. Не печатайте значения секретов в логи и отчёты.

`.env.example` содержит только имена и безопасные placeholder-значения. Не коммитьте `.env`, `application-local.properties` с реальными значениями и другие секретные файлы.

## Сборка и тесты

Для проверки компиляции и упаковки без запуска интеграционных тестов используйте:

```text
Windows: .\mvnw.cmd -DskipTests package
Ubuntu:  ./mvnw -DskipTests package
```

Тесты проекта находятся в `src/test`. Их нельзя запускать с production credentials; изоляция интеграционных тестов пока не гарантирована. Полный `test` выполняйте только после явной настройки изолированной тестовой БД и проверки, что конфигурация не указывает на production.

## Обнаруженные препятствия и пробелы

- На Ubuntu отсутствует executable bit у `mvnw` (`100644`); исправление в Git намеренно не выполнялось.
- В репозитории нет отслеживаемого `application-local.properties` и схемы/дампа БД, поэтому точная структура таблиц и способ первоначального наполнения не документированы.
- Не обнаружен готовый скрипт миграций или seed-данных; приложение может потребовать ручной подготовки локальной схемы.
- Точные версии MySQL и обязательные значения JPA-настроек в проекте не зафиксированы; используйте совместимую локальную MySQL и уточняйте требования у владельца проекта.
