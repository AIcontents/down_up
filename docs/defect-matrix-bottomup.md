# Матрица внедрённых дефектов — «снизу вверх»

`✗ k/n` — этап обнаружил дефект (упало k тестов из n); `—` — все тесты этапа прошли (дефект не замечен).

| ID | Слой | Внедрённый дефект | B1 | B2 | B3 | B4 | Впервые найден |
|---|---|---|---|---|---|---|---|
| D01 | Контроллер | POST /api/tasks отвечает 200 без заголовка Location вместо 201 | — | — | ✗ 28/77 | ✗ 3/7 | B3 |
| D02 | Контроллер | Заголовок из одних пробелов проходит валидацию (isBlank -> isEmpty) | — | — | ✗ 3/77 | — | B3 |
| D03 | Контроллер | Контроллер передаёт в сервис page и size в перепутанном порядке | — | — | ✗ 5/77 | ✗ 2/7 | B3 |
| D04 | Контроллер | Недопустимый переход статуса не превращается в 409 (падает в 500) | — | — | ✗ 12/77 | ✗ 1/7 | B3 |
| D05 | Сервис | Таблица переходов разрешает «переоткрыть» DONE -> IN_PROGRESS | — | ✗ 1/57 | ✗ 1/77 | — | B2 |
| D06 | Сервис | Граница срока: «сегодня» считается прошедшей датой (isBefore -> !isAfter) | — | ✗ 2/57 | ✗ 1/77 | — | B2 |
| D07 | Сервис | Заголовок не нормализуется (нет strip) ни при сохранении, ни при проверке уникальности | — | ✗ 10/57 | ✗ 5/77 | — | B2 |
| D08 | Сервис | Статистика не дополняет отсутствующие статусы нулями | — | ✗ 1/57 | ✗ 1/77 | — | B2 |
| D09 | Сервис | При PUT проверка уникальности не исключает саму редактируемую задачу | — | ✗ 2/57 | ✗ 1/77 | — | B2 |
| D10 | Сервис | Просроченные считаются от системных часов, а не от Clock сервиса | — | ✗ 1/57 | ✗ 1/77 | — | B2 |
| D11 | Репозиторий / БД | SQL «просрочено»: due_date <= ? (сегодняшние задачи считаются просроченными) | ✗ 1/28 | ✗ 2/57 | ✗ 2/77 | — | B1 |
| D12 | Репозиторий / БД | Сортировка списка по priority DESC как по строке (MEDIUM > LOW > HIGH) | ✗ 1/28 | ✗ 1/57 | ✗ 1/77 | — | B1 |
| D13 | Репозиторий / БД | Проверка дубликата не учитывает статус: завершённые задачи блокируют заголовок | ✗ 1/28 | ✗ 1/57 | ✗ 1/77 | — | B1 |
| D14 | Репозиторий / БД | Проверка дубликата собирает SQL конкатенацией строк (ломается на апострофе) | ✗ 1/28 | ✗ 1/57 | — | — | B1 |
| D15 | Репозиторий / БД | Колонка description в схеме VARCHAR(255), а валидация разрешает 1000 символов | ✗ 1/28 | ✗ 1/57 | ✗ 1/77 | — | B1 |
| D16 | Репозиторий / БД | Проверка дубликата сравнивает заголовки с учётом регистра (LOWER убран) | ✗ 3/28 | — | — | — | B1 |
| D17 | HTTP-адаптер | Content-Length считается в символах, а не в байтах (ломает кириллицу) | — | — | — | ✗ 1/7 | B4 |
| D18 | HTTP-адаптер | Адаптер отбрасывает query string запроса (передаёт только путь) | — | — | — | ✗ 1/7 | B4 |
| D19 | HTTP-адаптер | Тело запроса декодируется как ISO-8859-1 вместо UTF-8 | — | — | — | ✗ 1/7 | B4 |

## Сводка

Внедрено дефектов: 19; обнаружено: 19; не обнаружено: 0.

| Этап | Впервые найдено на этапе | Накопительно | Накопительно, % |
|---|---|---|---|
| B1 | 6 | 6 | 32% |
| B2 | 6 | 12 | 63% |
| B3 | 4 | 16 | 84% |
| B4 | 3 | 19 | 100% |

## По слоям

| Слой | Дефектов | Ожидаемый этап | Найдено на ожидаемом этапе | Найдено позже | Не найдено |
|---|---|---|---|---|---|
| Контроллер | 4 | B3 | 4 | 0 | 0 |
| Сервис | 6 | B2 | 6 | 0 | 0 |
| Репозиторий / БД | 6 | B1 | 6 | 0 | 0 |
| HTTP-адаптер | 3 | B4 | 3 | 0 | 0 |

## Какие тесты сработали первыми

- **D01** (B3): Bottom3ControllerWithServiceTest#changeStatus_missingOrUnknownStatus_returns400, Bottom3ControllerWithServiceTest#concurrentPosts_ofTheSameTitle_produceOne201AndSevenConflicts, Bottom3ControllerWithServiceTest#create_descriptionOf1000Characters_isAccepted_1001IsRejected
- **D02** (B3): Bottom3ControllerWithServiceTest#create_blankTitle_returns400AndStoresNothing
- **D03** (B3): Bottom3ControllerWithServiceTest#list_filtersByStatus, Bottom3ControllerWithServiceTest#list_isOrderedByPriorityThenDueDateThenId, Bottom3ControllerWithServiceTest#list_withPageAndSize_returnsTheRequestedSlice_andTheTotal
- **D04** (B3): Bottom3ControllerWithServiceTest#changeStatus_followsTheTransitionTable
- **D05** (B2): Bottom2ServiceWithRepositoryTest#changeStatus_followsTheTransitionTable_andPersistsTheResult
- **D06** (B2): Bottom2ServiceWithRepositoryTest#create_dueDateBoundary_todayIsAllowed_yesterdayIsNot, Bottom2ServiceWithRepositoryTest#update_unchangedPastDueDateIsKept_butANewPastDateIsRejected
- **D07** (B2): Bottom2ServiceWithRepositoryTest#create_blankTitle_isRejectedByTheServiceItself, Bottom2ServiceWithRepositoryTest#create_duplicateOfActiveTask_isRejected_ignoringCaseAndSurroundingSpaces, Bottom2ServiceWithRepositoryTest#create_stripsTheTitle_includingUnicodeWhitespace
- **D08** (B2): Bottom2ServiceWithRepositoryTest#stats_onEmptyDatabase_reportZeroForEveryStatus
- **D09** (B2): Bottom2ServiceWithRepositoryTest#update_keepingTheSameTitle_isNotADuplicateOfItself, Bottom2ServiceWithRepositoryTest#update_unchangedPastDueDateIsKept_butANewPastDateIsRejected
- **D10** (B2): Bottom2ServiceWithRepositoryTest#overdue_usesTheServiceClock_andTheStrictBoundary
- **D11** (B1): Bottom1RepositoryWithDatabaseTest#findOverdue_isStrictlyBeforeToday_activeOnly_oldestFirst
- **D12** (B1): Bottom1RepositoryWithDatabaseTest#findPage_isOrderedByPriorityThenDueDateThenId
- **D13** (B1): Bottom1RepositoryWithDatabaseTest#existsActiveWithTitle_ignoresFinishedTasks
- **D14** (B1): Bottom1RepositoryWithDatabaseTest#existsActiveWithTitle_treatsQuotesAndWildcardsLiterally
- **D15** (B1): Bottom1RepositoryWithDatabaseTest#textWithQuotesCyrillicAndSqlLookalikes_roundTripsAndIsNeverExecuted
- **D16** (B1): Bottom1RepositoryWithDatabaseTest#existsActiveWithTitle_canExcludeTheTaskBeingEdited, Bottom1RepositoryWithDatabaseTest#existsActiveWithTitle_ignoresCase_inLatinAndCyrillic, Bottom1RepositoryWithDatabaseTest#existsActiveWithTitle_treatsQuotesAndWildcardsLiterally
- **D17** (B4): Bottom4HttpEndToEndTest#cyrillicPayload_survivesTheWire
- **D18** (B4): Bottom4HttpEndToEndTest#queryString_reachesTheController
- **D19** (B4): Bottom4HttpEndToEndTest#cyrillicPayload_survivesTheWire

## Контрольный прогон

Эталонная (без дефектов) версия: B1: 28/28 зелёных за 1.91 с; B2: 57/57 зелёных за 2.78 с; B3: 77/77 зелёных за 3.36 с; B4: 7/7 зелёных за 3.59 с
