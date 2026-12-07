<p align="center">
  <img src="docs/assets/banner.png" alt="AlphaPrintExpress — Полиграфия. Технологии. Простые решения." width="100%">
</p>

<h1 align="center">AlphaPrintExpress</h1>

<p align="center">
  <strong>Полиграфия. Технологии. Простые решения.</strong><br>
  Разработано в типографии. Проверено на практике.
</p>

<p align="center">
  <img alt="Java 17" src="https://img.shields.io/badge/Java-17-097CBA?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot 3.5.16" src="https://img.shields.io/badge/Spring%20Boot-3.5.16-097CBA?style=flat-square&logo=springboot&logoColor=white">
  <img alt="MySQL" src="https://img.shields.io/badge/MySQL-Database-097CBA?style=flat-square&logo=mysql&logoColor=white">
  <img alt="Maven 3.9.5" src="https://img.shields.io/badge/Maven-3.9.5-097CBA?style=flat-square&logo=apachemaven&logoColor=white">
  <a href="https://github.com/ZyuMLik/AlphaPrintExpress/tree/v1.5.2"><img alt="Стабильная версия v1.5.2" src="https://img.shields.io/badge/Release-v1.5.2-101F4A?style=flat-square"></a>
  <a href="LICENSE"><img alt="Лицензия BUSL-1.1" src="https://img.shields.io/badge/License-BUSL--1.1-097CBA?style=flat-square"></a>
</p>

---

## О проекте

**AlphaPrintExpress** — веб-приложение для автоматизации повседневных задач цифровой типографии.

Проект вырос из реальных производственных потребностей: быстрого поиска бумаги, работы с остатками материалов, просмотра прайсов и выполнения полиграфических расчётов.

Разрабатывается и используется непосредственно в рабочей среде типографии.

Основная цель проекта — сделать повседневные производственные операции проще, быстрее и удобнее.

## Возможности

### 📚 Бумага и материалы

- Каталог бумаги и печатных материалов.
- Учёт остатков по филиалам.
- Поиск по названию, плотности и складской ячейке.
- Редактирование материалов.
- Журнал операций.
- Обновлённый интерфейс Papers v2.

### 💳 Прайсы

- Цены на бумагу и материалы.
- Тарифы цифровой печати.
- Стоимость ламинации.
- Стоимость постпечатной обработки.
- Обычные и агентские тарифы.
- Административное редактирование справочников.

### 🧮 Калькуляторы

- Расчёт стоимости печати.
- Расчёт раскладки изделий на печатном листе.
- Калькулятор плоттерной резки.
- Расчёт стоимости брошюр.

### 🔐 Управление доступом

- Авторизация пользователей.
- Разграничение прав доступа.
- Административное управление пользователями.
- Защита операций редактирования.

### 🐾 Профессор Шакти

Познавательный раздел с интересными фактами о полиграфии, технологиях и окружающем мире.

Потому что даже серьёзному производственному инструменту не помешает немного хорошего настроения.

## Скриншоты интерфейса

Рабочий интерфейс AlphaPrintExpress: Papers v2 уже обновлён, а прайсы и калькулятор представлены в текущем виде. Скриншоты сделаны в декабре 2026 года; на экранах Papers v2 включено сезонное оформление.

### Бумага — Papers v2

Каталог материалов, остатки по филиалам, поиск по названию, плотности и складской ячейке.

<p align="center">
  <img src="docs/assets/screenshots/papers-v2.png" alt="Papers v2 — каталог бумаги и остатков" width="100%">
</p>

### Редактирование материала и журнал операций

Изменение характеристик и количества материала, просмотр истории операций с остатками.

<table>
  <tr>
    <th width="36%">Редактор бумаги</th>
    <th width="64%">Журнал операций</th>
  </tr>
  <tr>
    <td valign="top"><img src="docs/assets/screenshots/paper-editor.png" alt="Редактирование бумаги и остатков" width="100%"></td>
    <td valign="top"><img src="docs/assets/screenshots/paper-journal.png" alt="Журнал операций с бумагой" width="100%"></td>
  </tr>
</table>

### Прайсы

Текущий рабочий модуль цен и тарифов цифровой печати. Обновление интерфейса запланировано.

<p align="center">
  <img src="docs/assets/screenshots/prices.png" alt="Текущий модуль прайсов цифровой печати" width="100%">
</p>

### Калькулятор стоимости

Действующий калькулятор с параметрами изделия, бумаги и постпечатной обработки. **Calculator 2.0 находится в разработке.**

<p align="center">
  <img src="docs/assets/screenshots/calculator.png" alt="Действующий калькулятор стоимости печати" width="85%">
</p>

## Технологический стек

| Направление | Технологии |
|---|---|
| Backend | Java 17, Spring Boot 3.5.16 |
| Web | Spring MVC, REST API |
| Security | Spring Security |
| Data Access | Spring Data JPA, Hibernate |
| Database | MySQL |
| Migrations | Flyway |
| Frontend | Thymeleaf, HTML, CSS, JavaScript, Bootstrap |
| Build | Maven 3.9.5, Maven Wrapper |
| Testing | JUnit, Spring Boot Test, Testcontainers |
| Infrastructure | Linux, systemd, Caddy, HTTPS |
| Version Control | Git, GitHub |

## Архитектура

Приложение построено на основе многослойной архитектуры Spring Boot.

```mermaid
flowchart TD
    Browser["Пользователь / браузер"]
    Proxy["Caddy / HTTPS (production)"]
    Security["Spring Security"]
    Controller["Spring MVC / REST Controllers"]
    View["Thymeleaf / HTML / CSS / JavaScript"]
    Service["Services / бизнес-логика и расчёты"]
    Repository["Spring Data JPA / Hibernate"]
    Database[("MySQL")]
    Migration["Flyway / миграции"]
    Browser --> Proxy --> Security --> Controller
    Controller --> View --> Browser
    Controller --> Service --> Repository --> Database
    Migration --> Database
    classDef ice fill:#EAF4FF,stroke:#097CBA,color:#101F4A;
    classDef main fill:#097CBA,stroke:#097CBA,color:#ffffff;
    class Browser,Proxy,View,Service,Repository,Database,Migration ice;
    class Security,Controller main;
```

- **Presentation Layer** — пользовательский интерфейс.
- **Controller Layer** — MVC- и REST-контроллеры.
- **Service Layer** — бизнес-логика и производственные расчёты.
- **Repository Layer** — взаимодействие с базой данных.
- **Database Layer** — хранение данных в MySQL.

## Структура проекта

| Каталог | Назначение |
|---|---|
| `src/main/java` | Серверная часть приложения |
| `src/main/resources/templates` | Thymeleaf-шаблоны |
| `src/main/resources/static` | CSS, JavaScript и изображения |
| `src/test` | Автоматизированные тесты |
| `db/migrations` | Миграции базы данных |
| `docs` | Техническая документация |
| `ops` | Инструменты и материалы эксплуатации |

## Локальный запуск

Для разработки необходимо подготовить изолированное локальное окружение.

**Основные требования:**

- JDK 17.
- MySQL 8.x.
- Git.
- Maven Wrapper (включён в репозиторий).

Клонируйте репозиторий и выберите стабильный тег `v1.5.2` либо соответствующую ветку разработки.

```bash
git clone https://github.com/ZyuMLik/AlphaPrintExpress.git
cd AlphaPrintExpress
git checkout v1.5.2
```

Создайте отдельную локальную базу данных и настройте переменные окружения согласно [`.env.example`](.env.example). Дополнительно задайте собственный локальный `APE_REMEMBER_ME_KEY`. Не используйте production-значения.

Файл `.env` не загружается Spring Boot автоматически.

> **Примечание:** для новой локальной БД предусмотрена синтетическая лабораторная схема и отдельный профиль Flyway с миграциями V1–V3. Порядок подготовки описан в руководстве ниже; полный запуск по нему с чистой установки пока не подтверждён.

Linux:

```bash
bash mvnw spring-boot:run
```

Windows (PowerShell):

```powershell
.\mvnw.cmd spring-boot:run
```

Адрес приложения по умолчанию: <http://localhost:8088>.

Подробности: [Руководство по локальной разработке](docs/local-development.md).

## Тестирование и безопасность

Разработка и тестирование выполняются в изолированном окружении.

- Рабочая база данных не используется для разработки.
- Действующие пароли и ключи не хранятся в исходном коде.
- Конфигурация окружения отделена от приложения.
- Используются синтетические тестовые данные.
- Изменения проходят тестирование и техническую проверку.

Правила работы с проектом описаны в [AGENTS.md](AGENTS.md).

## Развитие проекта

**Стабильная версия: 1.5.2**

Проект активно развивается.

Основные направления дальнейшей работы:

- [x] Обновление интерфейса Papers v2.
- [x] Журнал операций с бумагой.
- [x] Профессор Шакти.
- [x] Поддержка сезонного оформления.
- [ ] Calculator 2.0.
- [ ] Обновление интерфейса прайсов.
- [ ] Развитие производственных калькуляторов.
- [ ] Совершенствование управления доступом.
- [ ] Дальнейшая автоматизация развёртывания.
- [ ] Развитие серверной инфраструктуры.

## Подход к разработке

Проект развивается с использованием современных инструментов AI-assisted development, включая OpenAI Codex.

Искусственный интеллект помогает в проектировании, реализации, тестировании и анализе кода. Требования, архитектурные решения, приёмка и ответственность за результат остаются за автором проекта.

**Человек задаёт направление. ИИ помогает создавать.**

## Лицензия

AlphaPrintExpress — проект с доступным исходным кодом (Source Available), распространяемый по **[Business Source License 1.1 (BUSL-1.1)](LICENSE)**.

Код можно изучать, использовать вне производственной эксплуатации, модифицировать и распространять на условиях лицензии. Для собственных производственных задач небольших независимых типографий предусмотрено бесплатное использование: не более 20 регулярно работающих человек и одной производственной площадки в совокупности со связанными организациями, при соблюдении всех условий Additional Use Grant.

Для производственного использования за пределами этих условий требуется отдельное коммерческое соглашение. Установка, доработка и сопровождение также могут согласовываться отдельно.

Дата перехода первоначально опубликованных версий на GPL v3 — 7 декабря 2030 года (или ранее, согласно условиям LICENSE). Сторонние компоненты и обозначения сохраняют собственные условия использования.

[Условия лицензирования на русском языке](LICENSING.md) · [Связаться с автором](https://github.com/ZyuMLik)

## Автор

**Андрей — [ZyuMLik](https://github.com/ZyuMLik)**

Проект развивается в рамках APE — Alpha Platform Engineering.

*Проектируем основательно. Развиваем уверенно.*
