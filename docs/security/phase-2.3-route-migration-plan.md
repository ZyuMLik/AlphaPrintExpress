# Этап 2.3 — план замены глобального permitAll()

На момент подготовки плана проверена ветка developmentGPT, HEAD 1602c20b85cc0fedecdf1645aa80918bb20e67ed. Рабочее дерево тогда содержало ожидаемый незакоммиченный файл этого плана и не содержало других изменений. Анализ был статическим. Исходники и конфигурация приложения на этом этапе не изменялись, тесты и БД не запускались.

## Текущая проблема

SecurityConfig содержит requestMatchers("/**").permitAll() перед requestMatchers("/").authenticated(). Первый matcher поглощает все запросы, поэтому правило authenticated для корня недостижимо. @PreAuthorize продолжает работать для известных методов, но любой новый mapping наследует публичный URL-доступ.

В текущем HEAD GET /api/paperLogs уже имеет @PreAuthorize с ROLE_ADMIN и ROLE_SUPER_ADMIN. Поддержанный HEAD должен использовать ту же политику. Новое URL-правило должно повторять эту политику. Методные аннотации и сервисные проверки этапа 2.2 сохраняются как второй уровень.

## Целевая форма цепочки

Порядок правил должен быть таким:

1. CSRF остаётся включённым без глобальных исключений.
2. formLogin().permitAll() покрывает GET и POST /login. logout().permitAll() покрывает logout flow. POST login/logout всё равно требует CSRF.
3. Static allowlist покрывает точные GET и HEAD matchers для /favicon.ico, /favicon/**, /css/**, /js/**, /img/** и /webjars/** только при подтверждённом использовании. AccountStateFilter уже пропускает static GET/HEAD для common locations, /img/** и /favicon/**.
4. Public GET allowlist покрывает каталог, остатки, прайсы, страницы калькуляторов, about и clicker.
5. Public calculation POST allowlist явно включает /calculatorPricesResult, /calculatorPricesResultBrochures, /api/calculatorPricesResult и /api/plotterCirclesDiameter. Для них permitAll относится только к URL authorization. CSRF остаётся обязательным.
6. Public registration включает GET /addUser и POST /saveUser. Сервис регистрации создаёт новую запись с ROLE_USER.
7. GET и поддержанный HEAD /api/paperLogs получают hasAnyAuthority ROLE_ADMIN или ROLE_SUPER_ADMIN.
8. Administrative rules используют exact authorities. A означает ROLE_ADMIN, S означает ROLE_SUPER_ADMIN.
9. anyRequest().denyAll() является последним правилом.

Методные аннотации следует сохранить. URL authorization защищает сетевой вход, а @PreAuthorize защищает вызов контроллера при прямом method-level invocation. Не добавлять широкие /api/**.permitAll(), /**.authenticated() или новый catch-all permitAll().

## Матрица публичных маршрутов

Эта таблица является основной. Защищённая матрица и группы URL ниже служат перекрёстной проверкой тех же правил и не вводят отдельную политику.

| Метод | URL | Доступ | CSRF | Ожидаемый результат |
|---|---|---|---|---|
| GET, HEAD | / | permitAll | нет | 200 для anonymous и authenticated |
| GET, HEAD | /papers | permitAll | нет | 200 для anonymous и authenticated |
| GET, HEAD | /papersKrilova | permitAll | нет | 200 для anonymous и authenticated |
| GET, HEAD | /papersMarksa | permitAll | нет | 200 для anonymous и authenticated |
| GET, HEAD | /searchPapers | permitAll | нет | 200 для anonymous и authenticated |
| GET, HEAD | /prices | permitAll | нет | 200 для anonymous и authenticated |
| GET, HEAD | /calculatorCutting | permitAll | нет | 200, форма расчёта |
| GET, HEAD | /calculatorCuttingResult | permitAll | нет | 200, расчёт в памяти |
| GET, HEAD | /calculatorPrices | permitAll | нет | 200, форма расчёта |
| GET, HEAD | /calculatorPricesBrochures | permitAll | нет | 200, форма расчёта |
| GET, HEAD | /plotterCircles | permitAll | нет | 200 |
| GET, HEAD | /aboutCompany | permitAll | нет | 200 |
| GET, HEAD | /clicker | permitAll | нет | 200 |
| GET, HEAD | /calculatorPricesResult | permitAll where GET mapping exists | нет | проверяется по фактическому mapping |
| GET, HEAD | /calculatorPricesResultBrochures | permitAll where GET mapping exists | нет | проверяется по фактическому mapping |
| POST | /calculatorPricesResult, /calculatorPricesResultBrochures | permitAll | да | 200 с действительным token, 403 без/с неверным token |
| POST | /api/calculatorPricesResult, /api/plotterCirclesDiameter | permitAll | да | JSON 200 с token, 403 без/с неверным token |
| GET, HEAD | /api/papers, /api/papers/{id} | permitAll | нет | 200 |
| GET, HEAD | /api/plotterCircles, /api/plotterCircles/{id} | permitAll | нет | 200 |
| GET, HEAD | /api/devices/1 | denyAll | нет | Код сохраняется, публичный доступ запрещён до отдельного решения |
| GET, HEAD | /addUser | permitAll | нет | 200 |
| POST | /saveUser | permitAll | да | текущий registration flow, 403 без/с неверным token |
| GET | /login | formLogin permitAll | нет | 200 |
| POST | /login | formLogin permitAll | да | текущий authentication flow |
| GET | /logout | logout permitAll | нет | стандартный logout flow |
| POST | /logout | logout permitAll | да | redirect на / с действительным token, 403 без token |
| GET/HEAD | /favicon.ico, /favicon/**, /css/**, /js/**, /img/**, /webjars/** | permitAll | нет | ресурс или обычный 404 |

GET и HEAD /api/paperLogs в эту публичную матрицу не входят. Их URL-правило и методная аннотация должны разрешать A/S. Поддержка HEAD проверяется фактическим Spring MVC mapping и закрепляется отдельным тестом.

## Матрица защищённых маршрутов

| Метод | URL | Роль | Anonymous | USER/MANAGER | ADMIN | SUPER_ADMIN |
|---|---|---|---|---|---|---|
| GET | /adminPanel, /userEditing | S | login redirect или 401/403 по entry point | 403 | 403 | 200 |
| POST | /saveEditUser, /deleteUser | S + CSRF | denial | 403 | 403 | redirect с token |
| GET | /addNewPaper, /addNewPaperMarksa | A | denial | 403 | 200 | 200 только если также A |
| POST | /savePaper | A + CSRF | denial | 403 | redirect с token | 200/redirect только если также A |
| GET | /updatePaper | S | denial | 403 | 403 | 200 |
| POST | /deletePaper | S + CSRF | denial | 403 | 403 | redirect с token |
| GET | price editing forms | A | denial | 403 | 200 | 200 только если также A |
| POST | price save forms | A + CSRF | denial | 403 | redirect с token | 200/redirect только если также A |
| PUT | /api/papers | A + CSRF | 403 | 403 | 200 с token | 200 только если также A |
| PUT | /api/plotterCircles | A + CSRF | 403 | 403 | 200 с token | 200 только если также A |
| GET, HEAD | /api/paperLogs | A/S | login redirect или 401/403 | 403 | 200 | 200 |

ROLE_SUPER_ADMIN не является иерархическим родителем ROLE_ADMIN в текущем коде. S-only должен сохранять S-операции, но не получать A-операции. Комбинация A+S получает оба набора.

## Точные группы URL для реализации

Public MVC GET/HEAD: /, /papers, /papersKrilova, /papersMarksa, /searchPapers, /prices, /calculatorCutting, /calculatorCuttingResult, /calculatorPrices, /calculatorPricesResult, /calculatorPricesBrochures, /calculatorPricesResultBrochures, /plotterCircles, /aboutCompany, /clicker. HEAD проверяется только для реально существующих GET mappings.

Public calculation POST: /calculatorPricesResult, /calculatorPricesResultBrochures.

Public REST GET/HEAD: /api/papers, /api/papers/{id}, /api/plotterCircles, /api/plotterCircles/{id}. HEAD проверяется только для реально существующих GET mappings.

Public REST calculation POST: /api/calculatorPricesResult, /api/plotterCirclesDiameter.

Registration: GET /addUser and POST /saveUser.

Journal: GET и поддержанный HEAD /api/paperLogs require hasAnyAuthority("ROLE_ADMIN", "ROLE_SUPER_ADMIN"). Наличие HEAD подтверждается mapping-тестом, а для неподдержанного метода ожидается отказ.

ADMIN groups: GET /addNewPaper, /addNewPaperMarksa, all price editing/add forms, PUT /api/papers, PUT /api/plotterCircles, POST /savePaper and all price save endpoints.

SUPER_ADMIN groups: GET /adminPanel, /userEditing, /updatePaper, POST /saveEditUser, /deleteUser, /deletePaper.

Login/logout and static resources are separate infrastructure groups.

`/login` и `/logout` остаются отдельными точными маршрутами GET и POST. HEAD для них заранее не разрешается и считается поддержанным только после проверки фактической конфигурации Spring Security.

## Фильтры, redirects и Remember Me

Remember Me restoration happens before AccountStateFilter. The filter reloads the account by stable ID on each authenticated dynamic request. A role change is therefore visible to the new URL authorization decision. A deleted account gets 401. Database lookup failure gets 503 without authorizing from stale authorities.

Protected MVC pages should retain the current login redirect behavior. The project has no API-specific AuthenticationEntryPoint. A protected REST request may therefore redirect to /login instead of returning JSON 401. Record the actual current behavior in tests before migration. Introducing a JSON entry point is a separate approved change.

Anonymous public GETs skip AccountStateFilter because there is no authenticated principal. Authenticated public pages still pass through the current freshness lookup. Static GET/HEAD paths are skipped by the filter in its configured common locations and explicit image/favicon paths. Every public MVC row above receives separate GET and HEAD checks. The test asserts status, view or redirect contract, and absence of an authentication redirect for both anonymous and authenticated sessions.

## CSRF and AJAX

Do not change csrf(Customizer.withDefaults()). Thymeleaf th:action forms receive the hidden _csrf field. JavaScript reads token and header name from blocks.html meta tags. The migration must preserve valid-header tests for /api/calculatorPricesResult, /api/plotterCirclesDiameter, /api/plotterCircles and /api/papers.

Test role denial with a valid CSRF token and test CSRF denial with no token or an invalid token. Verify that neither path calls a protected service when the request is rejected.

## Isolated regression tests

Use @WebMvcTest with SecurityConfig, mock repositories and mock services, isolated properties, and DataSource/JPA auto-configuration excluded.

- Route allowlist tests for anonymous GET pages, paper JSON, plotter reference reads, public calculations, registration, login, logout and every local static prefix.
- Unknown-path and unknown-method tests that expect denyAll behavior.
- Journal tests for anonymous, ROLE_USER, ROLE_ADMIN, ROLE_SUPER_ADMIN and combinations. Verify PaperLogsService is never called on denial.
- ADMIN tests for paper add/save, all price forms/saves, PUT /api/papers and PUT /api/plotterCircles.
- SUPER_ADMIN tests for admin pages, user mutation, paper delete and paper delete form.
- Combined A+S test for both operation families and S-only test proving A routes remain denied.
- Missing and invalid CSRF tests for every state-changing family. Valid CSRF tests verify service invocation only for an allowed role.
- Remember Me role refresh, role revocation, account deletion and database failure on one protected MVC route and one protected REST route.
- Static resource tests confirm resources remain public and do not create needless AccountStateFilter lookups.

Before implementation, compare mappings from controllers with th:action targets and fetch URLs. Include /login, /logout, relative fetch paths under /api, and every resource prefix from blocks.html. This prevents denyAll from blocking a route that existing templates use.

## Compatibility risks

- Existing @RequestMapping methods without HTTP method restrictions may accept more verbs than templates use. Route migration should use method-specific matchers where possible. Narrowing controller annotations requires a separate compatibility review.
- /api/devices/1 is an existing synthetic endpoint. It is excluded from the public allowlist. Preserve the code for now and add a negative access test. Never allow /api/devices/** by prefix.
- /api/paperLogs is now A/S at method level and must be A/S at URL level.
- A missing route from the inventory will become fail-closed. This is intentional but must be covered by the pre-migration inventory comparison.
- A valid URL allow rule does not override @PreAuthorize. A permitAll calculation still requires CSRF.
- S-only and A+S behavior must be tested because there is no role hierarchy.
- Public POST calculations use a session CSRF token. A blanket API permit rule or CSRF exclusion would break the public calculator.

## Implementation sequence

1. Freeze the route and client inventory and record current response statuses and redirects.
2. Add explicit static and public rules without changing method annotations.
3. Add explicit A, S and A/S rules. Keep method annotations and service checks.
4. Add final anyRequest().denyAll().
5. Run isolated MVC/security tests, CSRF tests, role combinations, Remember Me tests and route inventory comparison.
6. Have Astra and Зюмлик-Страж independently review the matcher order and any intentional status changes.

## Expected result

Public paper, inventory, prices, calculators, registration, login, logout and static resources retain their contract. A-only writes and S-only writes retain current roles. Paper-log reads require A or S. Unknown paths and methods fail closed. CSRF remains enabled for all state-changing requests. No production code or database changes are part of this plan.

## Дополнение после независимого аудита

Ниже приведены обязательные уточнения к матрице и плану внедрения. Они имеют приоритет над более ранними формулировками этого документа.

### Точный allowlist статических ресурсов

Статические ресурсы разрешаются отдельными method-specific matchers для GET и HEAD:

- `/favicon.ico`
- `/favicon/**`
- `/css/**`
- `/js/**`
- `/img/**`
- `/webjars/**` только если такой префикс подтверждён фактическим набором ресурсов

Пример структуры правил — `requestMatchers(HttpMethod.GET, ...)` и отдельный эквивалент для `HttpMethod.HEAD`. Нельзя разрешать запись по этим префиксам. Тесты должны проверять каждый используемый префикс, GET и HEAD существующего ресурса, 404 отсутствующего ресурса, POST/PUT/DELETE по тому же пути и дополнительные сегменты.

### Ошибки и DispatcherType.ERROR

Для стандартного обработчика ошибок требуется разрешить составным matcher только сочетание `DispatcherType.ERROR` и точного `/error`, чтобы отказ или исключение не превращались в цикл повторной авторизации. Обобщённое разрешение всех ERROR dispatch запрещено. Обработчик обязан отдавать только общий статус и безопасное сообщение. Stack trace, SQL, credentials и внутренние пути не включаются в ответ.

Регрессионные проверки должны покрывать следующие результаты:

| Сценарий | Ожидаемый результат |
|---|---|
| Ошибка валидации HTML-формы | Сохраняется фактический MVC-контракт конкретной формы, включая view, model или redirect. Нельзя заменять его общим ожиданием 400 |
| Malformed JSON или malformed request parameter для REST | 400 без stack trace и без вызова изменяющего сервиса |
| Запрещённый защищённый маршрут | Ответ определяется реальным entry point. Для аутентифицированного запроса ожидается 403, без данных журнала или других ресурсов |
| Известный маршрут с отсутствующим объектом | 404 без stack trace |
| Непредвиденное исключение контроллера | 500 с общим телом и без stack trace |

Проверяются также анонимный запрос, авторизованный запрос, внутренний `DispatcherType.ERROR` на `/error` и отрицательные ERROR dispatch на `/adminPanel`, `/api/paperLogs` и PUT-маршрутах. Последние не должны обходить URL authorization или вызывать сервисы. Ошибки не должны перенаправлять на `/login` по кругу.

### Неизвестные URL и formLogin

В текущей конфигурации используется `formLogin()` без отдельного API `AuthenticationEntryPoint`, поэтому неизвестный URL после `anyRequest().denyAll()` проверяется раздельно:

| Клиент | Ожидаемый результат, который должен подтвердить тест |
|---|---|
| Anonymous MVC | redirect на `/login` через form entry point, если запрос считается аутентификационным |
| Authenticated MVC | 403 |
| Anonymous API-клиент с `Accept: application/json` | проверяется фактическое поведение того же form entry point. План не предполагает автоматический JSON 401 |
| Authenticated API-клиент | 403 |

Для каждого случая тестируется неизвестный путь без завершающего slash, с завершающим slash и с дополнительным сегментом. Тест фиксирует status, `Location`, content type и отсутствие тела с внутренними данными. Если фактический entry point отличается, это отражается в baseline и становится частью согласованного контракта. Отдельный JSON entry point в эту задачу не добавляется.

### Демонстрационный API

`GET` и HEAD `/api/devices/1` не входят в публичный allowlist. Код маршрута пока сохраняется. Нужны отрицательные проверки для anonymous, `ROLE_USER`, `ROLE_MANAGER`, `ROLE_ADMIN` и `ROLE_SUPER_ADMIN`, а также для `/api/devices/1/` и `/api/devices/1/extra`. Любой будущий потребитель должен получить отдельное решение о роли и точном методе.

### Исправленная матрица спорных и пересекающихся путей

| Метод | Путь | Доступ |
|---|---|---|
| GET, HEAD | `/api/papers` | public |
| PUT | `/api/papers` | `ROLE_ADMIN` |
| GET, HEAD | `/api/papers/{id}` | public |
| GET, HEAD | `/api/plotterCircles` и `/api/plotterCircles/{id}` | public |
| PUT | `/api/plotterCircles` | `ROLE_ADMIN` |
| GET, HEAD | `/calculatorPricesResult` и `/calculatorPricesResultBrochures` | public only where a GET mapping exists |
| POST | `/calculatorPricesResult` и `/calculatorPricesResultBrochures` | public with CSRF |
| GET, HEAD | `/api/paperLogs` | `ROLE_ADMIN` or `ROLE_SUPER_ADMIN` |
| GET, HEAD | `/api/paperLogs/`, extra segments | deny unless an exact mapping is deliberately added |
| GET | `/logout` | exact logout flow, permitted; observed HEAD result is 302 |
| POST | `/logout` | exact logout flow, valid CSRF required |

The aliases `/calculatorPrices`, `/calculatorPricesResult`, `/calculatorPricesBrochures` and `/calculatorPricesResultBrochures` must be enumerated from the controller mappings. A public GET rule must never authorize a POST, PUT or DELETE sharing the same path. Tests cover an unexpected method, a trailing slash and an additional segment for every alias, `/api/papers` and `/api/plotterCircles`.

### Logout, roles and sessions

Use an explicit logout configuration equivalent to `.logout(logout -> logout.logoutUrl("/logout").logoutSuccessUrl("/").permitAll())`, without a wildcard `/logout/**`. Verify anonymous GET `/logout`, anonymous POST without CSRF, authenticated POST with a token and authenticated POST without a token. The expected failures are deterministic and must not expose session data.

The matrix distinguishes `ROLE_USER`, `ROLE_MANAGER`, `ROLE_ADMIN` and `ROLE_SUPER_ADMIN`, including combinations. There is no role hierarchy. `ROLE_MANAGER` receives no additional permission merely because it is authenticated. `/api/paperLogs` remains restricted to `ROLE_ADMIN` or `ROLE_SUPER_ADMIN`, and a multi-role user is allowed only when one of those exact authorities is present.

Session tests obtain a CSRF token from the real HTML page and reuse the same `MockHttpSession` for registration, public calculator POSTs and protected writes. They also cover Remember Me restoration, a role change or account deletion followed by the next request, and a data-source failure that must fail closed with a controlled 503 rather than use stale authorities.

### Test profile and real security chain

All applicable isolated MVC/rendering/security classes must be present in the mysql-it Surefire positive include list, including route, journal, calculator and price rendering tests. Each HTTP-rights test must load the production `SecurityConfig`, real filters and method security. A simplified test chain containing `permitAll()` is invalid evidence. Full-context and MySQL/Testcontainers tests remain in Failsafe and are excluded from the no-database Surefire run.

### Подтверждение реализации этапа 2.3

The ERROR policy is implemented with a composite matcher for `DispatcherType.ERROR` plus `/error`. Isolated Java 17 runs cover protected ERROR dispatch, public MVC and REST GET/HEAD, static files and missing files, CSRF, role combinations, paper logs, calculators, paper administration and price forms. The observed Spring Security behavior is `HEAD /login -> 404` and `HEAD /logout -> 302`.

### Baseline, post-change verification and operational rollback

Before implementation, record branch, HEAD, clean status, effective Maven profile, controller mapping inventory and the SHA-256 of the currently deployed JAR. Record configuration and environment names without secret values. Run the route baseline and the isolated security regression suite.

After the change, repeat the route matrix, CSRF, session, error-dispatch and static-resource checks, then inspect the JAR hash and startup logs for unexpected data-source or error-handler changes. Verify that public paper, inventory, price and calculator flows still work.

If a deployed build fails health checks or route smoke tests, stop the new instance and restore the previously recorded JAR through the deployment runbook, then repeat health and route checks. This is an operational restoration of the running application. `git revert` is a separate source-history action and is not a substitute for restoring the previous running JAR. The current task performs no deployment.
