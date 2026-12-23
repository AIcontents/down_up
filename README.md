# TaskAPI — интеграционное тестирование «сверху вниз» и «снизу вверх»

Учебный проект для заданий по интеграционному тестированию: небольшой REST-сервис «Менеджер задач» на **чистой
Java 17** (без Spring) + H2 и **два набора тестов JUnit 5** на одном коде — они подключают модули в разном порядке.

```
HttpServerAdapter → TaskController → TaskService → TaskRepository (JDBC) → H2
   (JDK HttpServer)    (REST, 400/404/…)   (бизнес-правила)    (SQL, схема)
```

## Два порядка интеграции

| | Сверху вниз (top-down) | Снизу вверх (bottom-up) |
|---|---|---|
| Что подменяется | нижние модули — **заглушками** (stubs) | верхние модули — **драйверами** (тесты-вызывающие) |
| Вспомогательный код | `stubs/` — 272 строки | `drivers/` — 195 строк |
| Этап 1 | **S1** контроллер + `StubTaskService` — 47 тестов | **B1** репозиторий + БД — 28 тестов |
| Этап 2 | **S2** + сервис, `StubTaskRepository` — 45 | **B2** + сервис — 57 |
| Этап 3 | **S3** + репозиторий и БД — 20 | **B3** + контроллер — 77 |
| Этап 4 | **S4** + HTTP-адаптер, реальный сокет — 6 | **B4** + HTTP-адаптер, реальный клиент — 7 |
| Тест-классы | `Stage1…Stage4*Test` | `Bottom1…Bottom4*Test` |

Всего 287 тестов (118 + 169). Драйверы: `RepositoryDriver` (вызывает репозиторий напрямую и умеет смотреть в таблицы),
`ServiceDriver` (вызывает сервис), `ControllerDriver` (собирает `HttpRequest` и читает `HttpResponse`).

Как этапы выглядели бы в Spring Boot (проект на нём не строился — это соответствие для переноса):

| Этап | Spring Boot |
|---|---|
| S1 | `@WebMvcTest(TaskController.class)` + `@MockitoBean TaskService` |
| S2 | `@WebMvcTest` + `@Import(TaskService.class)` + `@MockitoBean TaskRepository` |
| S3 / B3 | `@SpringBootTest` + `@AutoConfigureMockMvc` + H2 (или Testcontainers PostgreSQL) |
| S4 / B4 | `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `TestRestTemplate` |
| B1 | `@DataJpaTest` (репозиторий и БД) |
| B2 | `@DataJpaTest` + `@Import(TaskService.class)` или `@SpringBootTest(webEnvironment = NONE)` |

## Запуск

**Maven** (JDK 17+):

```
mvn test                                   # все тесты
mvn test -Dtest='Stage1*'                  # один этап сверху вниз (Stage1…Stage4)
mvn test -Dtest='Bottom1*'                 # один этап снизу вверх (Bottom1…Bottom4)
mvn compile exec:java                      # запустить сервис на http://127.0.0.1:8080
```

> `pom.xml` проверен только на корректность XML: в среде, где проект собирался, не было доступа к Maven Central.
> Сами тесты запускались напрямую (`javac` + JUnit Platform Launcher, `tools/StageRunner.java`) — это путь ниже.

**Без Maven** (Linux / WSL / Ubuntu):

```
bash tools/setup_libs_ubuntu.sh            # JDK + библиотеки из пакетов ОС, jar-файлы копируются в ./lib
bash tools/run_stages.sh                   # оба набора; аргумент topdown | bottomup — только один
```

С Maven `./lib` заполняется так: `mvn dependency:copy-dependencies -DoutputDirectory=lib`.

## Матрицы внедрённых дефектов

```
python3 tools/defect_matrix.py                    # «сверху вниз»  → docs/defect-matrix.md
python3 tools/defect_matrix.py --suite bottomup   # «снизу вверх» → docs/defect-matrix-bottomup.md
python3 tools/compare_suites.py                   # сравнение     → docs/comparison.md
```

Скрипт по очереди внедряет 19 дефектов (точная подмена фрагмента кода, список — в начале `tools/defect_matrix.py`),
прогоняет четыре этапа выбранного набора и записывает, какой этап впервые замечает дефект. Один набор — около 5 минут.
`--only D01,D11` — подмножество дефектов.

## REST API

| Метод и путь | Назначение | Ответы |
|---|---|---|
| `POST /api/tasks` | создать | 201 + `Location`, 400, 409 (дубликат), 422 (срок в прошлом) |
| `GET /api/tasks?status=&page=&size=` | список (приоритет ↓, срок ↑, id ↑) | 200, 400 |
| `GET /api/tasks/{id}` | прочитать | 200, 400, 404 |
| `PUT /api/tasks/{id}` | изменить | 200, 400, 404, 409, 422 |
| `PATCH /api/tasks/{id}/status` | сменить статус | 200, 400, 404, 409 |
| `DELETE /api/tasks/{id}` | удалить | 204, 404, 409 (задача в работе) |
| `GET /api/tasks/overdue` | просроченные | 200 |
| `GET /api/tasks/stats` | счётчики по статусам | 200 |

Правила: заголовок обрезается (`strip`), не пустой, до 100 символов и уникален среди активных задач без учёта регистра
(гарантируется уникальным индексом в БД); описание до 1000 символов; срок не в прошлом (сегодня можно);
переходы `NEW → IN_PROGRESS | CANCELLED`, `IN_PROGRESS → DONE | CANCELLED`, `DONE` и `CANCELLED` финальные;
финальные задачи не редактируются; задачу `IN_PROGRESS` удалить нельзя.

## Что лежит в docs/

`defect-matrix.md`, `defect-matrix-bottomup.md`, `comparison.md` — таблицы; `docs/logs/` — сырые выводы запусков:
`run1…run4-*` — задание «сверху вниз» (первый зелёный прогон, падения exploratory-тестов, после исправлений, итог),
`bu-run1-*` — первый прогон «снизу вверх» (10 падений), `bu-run2-fixed-*` — после исправлений,
`v1-localization.txt` — итоговые наборы на исходном коде (где впервые виден каждый реальный дефект),
`final-run-all.txt` — итоговый прогон, `defect-matrix*.json` — матрицы в машиночитаемом виде.
