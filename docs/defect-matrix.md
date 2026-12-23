# Матрица внедрённых дефектов — «сверху вниз»

`✗ k/n` — этап обнаружил дефект (упало k тестов из n); `—` — все тесты этапа прошли (дефект не замечен).

| ID | Слой | Внедрённый дефект | S1 | S2 | S3 | S4 | Впервые найден |
|---|---|---|---|---|---|---|---|
| D01 | Контроллер | POST /api/tasks отвечает 200 без заголовка Location вместо 201 | ✗ 3/47 | ✗ 5/45 | ✗ 17/20 | ✗ 2/6 | S1 |
| D02 | Контроллер | Заголовок из одних пробелов проходит валидацию (isBlank -> isEmpty) | ✗ 2/47 | — | — | — | S1 |
| D03 | Контроллер | Контроллер передаёт в сервис page и size в перепутанном порядке | ✗ 3/47 | ✗ 1/45 | ✗ 2/20 | ✗ 2/6 | S1 |
| D04 | Контроллер | Недопустимый переход статуса не превращается в 409 (падает в 500) | ✗ 1/47 | ✗ 12/45 | ✗ 1/20 | ✗ 1/6 | S1 |
| D05 | Сервис | Таблица переходов разрешает «переоткрыть» DONE -> IN_PROGRESS | — | ✗ 1/45 | ✗ 1/20 | — | S2 |
| D06 | Сервис | Граница срока: «сегодня» считается прошедшей датой (isBefore -> !isAfter) | — | ✗ 2/45 | — | — | S2 |
| D07 | Сервис | Заголовок не нормализуется (нет strip) ни при сохранении, ни при проверке уникальности | — | ✗ 4/45 | ✗ 2/20 | — | S2 |
| D08 | Сервис | Статистика не дополняет отсутствующие статусы нулями | — | ✗ 1/45 | ✗ 1/20 | — | S2 |
| D09 | Сервис | При PUT проверка уникальности не исключает саму редактируемую задачу | — | ✗ 2/45 | ✗ 1/20 | — | S2 |
| D10 | Сервис | Просроченные считаются от системных часов, а не от Clock сервиса | — | ✗ 1/45 | ✗ 1/20 | — | S2 |
| D11 | Репозиторий / БД | SQL «просрочено»: due_date <= ? (сегодняшние задачи считаются просроченными) | — | — | ✗ 2/20 | — | S3 |
| D12 | Репозиторий / БД | Сортировка списка по priority DESC как по строке (MEDIUM > LOW > HIGH) | — | — | ✗ 1/20 | — | S3 |
| D13 | Репозиторий / БД | Проверка дубликата не учитывает статус: завершённые задачи блокируют заголовок | — | — | ✗ 1/20 | — | S3 |
| D14 | Репозиторий / БД | Проверка дубликата собирает SQL конкатенацией строк (ломается на апострофе) | — | — | ✗ 1/20 | — | S3 |
| D15 | Репозиторий / БД | Колонка description в схеме VARCHAR(255), а валидация разрешает 1000 символов | — | — | ✗ 1/20 | — | S3 |
| D16 | Репозиторий / БД | Проверка дубликата сравнивает заголовки с учётом регистра (LOWER убран) | — | — | — | — | не найден |
| D17 | HTTP-адаптер | Content-Length считается в символах, а не в байтах (ломает кириллицу) | — | — | — | ✗ 1/6 | S4 |
| D18 | HTTP-адаптер | Адаптер отбрасывает query string запроса (передаёт только путь) | — | — | — | ✗ 1/6 | S4 |
| D19 | HTTP-адаптер | Тело запроса декодируется как ISO-8859-1 вместо UTF-8 | — | — | — | ✗ 1/6 | S4 |

## Сводка

Внедрено дефектов: 19; обнаружено: 18; не обнаружено: 1.

| Этап | Впервые найдено на этапе | Накопительно | Накопительно, % |
|---|---|---|---|
| S1 | 4 | 4 | 21% |
| S2 | 6 | 10 | 53% |
| S3 | 5 | 15 | 79% |
| S4 | 3 | 18 | 95% |

## По слоям

| Слой | Дефектов | Ожидаемый этап | Найдено на ожидаемом этапе | Найдено позже | Не найдено |
|---|---|---|---|---|---|
| Контроллер | 4 | S1 | 4 | 0 | 0 |
| Сервис | 6 | S2 | 6 | 0 | 0 |
| Репозиторий / БД | 6 | S3 | 5 | 0 | 1 |
| HTTP-адаптер | 3 | S4 | 3 | 0 | 0 |

## Какие тесты сработали первыми

- **D01** (S1): Stage1ControllerWithStubServiceTest#create_titleOf100Characters_isAccepted_101IsRejected, Stage1ControllerWithStubServiceTest#create_validRequest_returns201WithLocationAndTaskBody, Stage1ControllerWithStubServiceTest#create_withTitleOnly_passesNullForOptionalFields
- **D02** (S1): Stage1ControllerWithStubServiceTest#create_blankTitle_returns400AndNeverCallsService
- **D03** (S1): Stage1ControllerWithStubServiceTest#list_passesStatusPageAndSizeToService, Stage1ControllerWithStubServiceTest#list_serializesThePageEnvelope, Stage1ControllerWithStubServiceTest#list_withoutParameters_usesDefaults
- **D04** (S1): Stage1ControllerWithStubServiceTest#changeStatus_whenServiceRejectsTransition_returns409
- **D05** (S2): Stage2ControllerAndServiceTest#changeStatus_followsTheTransitionTable
- **D06** (S2): Stage2ControllerAndServiceTest#create_dueDateBoundary_todayIsAllowed_yesterdayIsNot, Stage2ControllerAndServiceTest#update_unchangedPastDueDateIsKept_butANewPastDateIsRejected
- **D07** (S2): Stage2ControllerAndServiceTest#create_duplicateOfActiveTask_returns409_ignoringCaseAndSurroundingSpaces, Stage2ControllerAndServiceTest#create_titleWithUnicodeWhitespace_isNormalisedTheSameWayItIsValidated, Stage2ControllerAndServiceTest#create_trimsTheTitle_andChecksUniquenessByTheTrimmedValue
- **D08** (S2): Stage2ControllerAndServiceTest#stats_fillsMissingStatusesWithZero_andReportsOverdue
- **D09** (S2): Stage2ControllerAndServiceTest#update_keepingTheSameTitle_isNotADuplicateOfItself, Stage2ControllerAndServiceTest#update_unchangedPastDueDateIsKept_butANewPastDateIsRejected
- **D10** (S2): Stage2ControllerAndServiceTest#overdue_asksTheRepositoryAboutTodayAccordingToTheClock
- **D11** (S3): Stage3FullStackWithDatabaseTest#overdue_containsOnlyActiveTasksDueStrictlyBeforeToday, Stage3FullStackWithDatabaseTest#stats_countsEveryStatusAndTheOverdueTasks
- **D12** (S3): Stage3FullStackWithDatabaseTest#list_isOrderedByPriorityThenDueDateThenId
- **D13** (S3): Stage3FullStackWithDatabaseTest#create_sameTitleAsFinishedTask_isAllowed
- **D14** (S3): Stage3FullStackWithDatabaseTest#create_titleWithApostrophe_isStoredAndRecognisedAsDuplicate
- **D15** (S3): Stage3FullStackWithDatabaseTest#create_descriptionOfMaximumLength_isPersisted
- **D17** (S4): Stage4EndToEndHttpTest#cyrillicPayload_survivesTheWire
- **D18** (S4): Stage4EndToEndHttpTest#queryString_reachesTheController
- **D19** (S4): Stage4EndToEndHttpTest#cyrillicPayload_survivesTheWire

## Контрольный прогон

Эталонная (без дефектов) версия: S1: 47/47 зелёных за 1.6 с; S2: 45/45 зелёных за 1.73 с; S3: 20/20 зелёных за 2.68 с; S4: 6/6 зелёных за 3.3 с
