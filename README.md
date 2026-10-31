# AlphaPrintExpress

AlphaPrintExpress (APE) — Spring Boot-приложение для публичного просмотра ассортимента, остатков и цен типографии, расчётов печати и административного редактирования данных с авторизацией.

## Технологии

- Java 17;
- Spring Boot 3.2.3;
- Spring MVC, Thymeleaf, Spring Security 6;
- Spring Data JPA/Hibernate и MySQL Connector/J;
- Maven Wrapper (Maven 3.9.5);
- Lombok, Bootstrap и JavaScript-ресурсы.

## Структура

- `src/main/java/.../controller` — web- и REST-контроллеры;
- `src/main/java/.../service` — сервисный слой;
- `src/main/java/.../repository` — JPA-репозитории;
- `src/main/java/.../model` — сущности и модели калькуляторов;
- `src/main/resources/templates` — Thymeleaf-шаблоны;
- `src/main/resources/static` — CSS, JavaScript, изображения;
- `src/main/resources/application.properties` — общие настройки (порт 8088 и документация datasource);
- `src/test` — тесты Spring Boot.

## Быстрый старт

1. Клонируйте приватный репозиторий и перейдите на `developmentGPT`.
2. Установите JDK 17 и MySQL 8.x (или совместимую локальную версию). Инструкции для Windows 11 и Ubuntu приведены в [docs/local-development.md](docs/local-development.md).
3. Скопируйте `.env.example` в локальный файл или задайте те же переменные в окружении. Spring Boot сам по себе файл `.env` не читает.
4. Создайте отдельную локальную БД и пользователя, затем задайте `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` и `SPRING_DATASOURCE_PASSWORD`.
5. При необходимости включите профиль: `SPRING_PROFILES_ACTIVE=local`.
6. Запустите приложение:
   - Windows: `mvnw.cmd spring-boot:run`;
   - Ubuntu: `./mvnw spring-boot:run` после `chmod +x mvnw`.
7. Откройте <http://localhost:8088>.

Сборка без запуска приложения: `mvnw.cmd -DskipTests package` (Windows) или `./mvnw -DskipTests package` (Ubuntu). Интеграционные тесты не запускаются этой командой намеренно: их изоляция от production пока не гарантирована.

## Профиль и секреты

Профиль `local` включается через `SPRING_PROFILES_ACTIVE=local` или параметр `--spring.profiles.active=local`. Если нужны дополнительные настройки, создайте неотслеживаемый `src/main/resources/application-local.properties`; шаблон переменных есть в `.env.example`. Не помещайте туда production URL, пароли или ключи. Передавайте значения через переменные процесса, IDE Run Configuration или секретное хранилище CI; `.env` не является встроенным механизмом Spring Boot.

Никогда не отправляйте в Git пароли, токены, приватные ключи, production JDBC-адреса, дампы/экспорты БД, локальные `application-*.properties` с секретами и логи с чувствительными данными. Проверяйте `git status` перед публикацией.

## Ограничения разработки

Разработка и тестирование должны использовать только отдельную локальную/тестовую MySQL. Не подключайтесь к VPS или production MySQL. Не изменяйте формулы калькулятора и справочники цен без отдельного согласования. См. [AGENTS.md](AGENTS.md) и подробное руководство в [docs/local-development.md](docs/local-development.md).
