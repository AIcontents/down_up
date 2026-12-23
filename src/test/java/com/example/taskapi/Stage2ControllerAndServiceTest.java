package com.example.taskapi;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.repository.UniqueConstraintViolationException;
import com.example.taskapi.service.DefaultTaskService;
import com.example.taskapi.stubs.StubTaskRepository;
import com.example.taskapi.support.TestClock;
import com.example.taskapi.support.Tasks;
import com.example.taskapi.web.HttpResponse;
import com.example.taskapi.web.TaskController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.example.taskapi.support.Api.body;
import static com.example.taskapi.support.Api.delete;
import static com.example.taskapi.support.Api.get;
import static com.example.taskapi.support.Api.json;
import static com.example.taskapi.support.Api.patch;
import static com.example.taskapi.support.Api.post;
import static com.example.taskapi.support.Api.put;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * STAGE 2 - the service is plugged in below the controller.
 * Real: TaskController + DefaultTaskService. Replaced by a stub: TaskRepository (and the database under it).
 * Goal: check the integration controller <-> service (parsed values reach the rules, rule violations come
 * back as the right HTTP status) and the service <-> repository contract (which calls it makes, with what arguments).
 */
@Tag("stage2")
class Stage2ControllerAndServiceTest {

    private StubTaskRepository repository;
    private TaskController controller;

    @BeforeEach
    void setUp() {
        repository = new StubTaskRepository();
        controller = new TaskController(new DefaultTaskService(repository, TestClock.FIXED));
    }

    // ------------------------------------------------------------------ create

    @Test
    void create_withTitleOnly_returns201AndAppliesDefaults() {
        HttpResponse response = controller.handle(post("/api/tasks", body("title", "Write report")));

        assertEquals(201, response.status());
        assertEquals("/api/tasks/1", response.header("Location"));
        JsonNode json = json(response);
        assertEquals("NEW", json.get("status").asText());
        assertEquals("MEDIUM", json.get("priority").asText());
        assertTrue(json.get("dueDate").isNull());
        assertEquals("2024-05-11T09:00:00Z", json.get("createdAt").asText());
        assertEquals(1, repository.saveCount());
    }

    @Test
    void create_trimsTheTitle_andChecksUniquenessByTheTrimmedValue() {
        HttpResponse response = controller.handle(post("/api/tasks", body("title", "  Write report  ")));

        assertEquals("Write report", json(response).get("title").asText());
        assertEquals("Write report", repository.stored(1).orElseThrow().getTitle());
        assertEquals("Write report", repository.lastExistsTitle);
        assertNull(repository.lastExistsExcludeId);
    }

    @ParameterizedTest(name = "due date {0} -> HTTP {1}")
    @CsvSource({"2024-05-10,422", "2024-05-11,201", "2024-05-12,201"})
    void create_dueDateBoundary_todayIsAllowed_yesterdayIsNot(String dueDate, int expectedStatus) {
        HttpResponse response = controller.handle(post("/api/tasks", body("title", "Report", "dueDate", dueDate)));

        assertEquals(expectedStatus, response.status(), response.body());
        if (expectedStatus == 422) {
            assertEquals("INVALID_DUE_DATE", json(response).get("error").asText());
            assertEquals(0, repository.saveCount());
        }
    }

    @Test
    void create_duplicateOfActiveTask_returns409_ignoringCaseAndSurroundingSpaces() {
        repository.with(Tasks.active(null, "Buy milk"));

        HttpResponse response = controller.handle(post("/api/tasks", body("title", "  buy MILK ")));

        assertEquals(409, response.status());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
        assertEquals(0, repository.saveCount());
    }

    @Test
    void create_sameTitleAsFinishedTask_isAllowed() {
        repository.with(Tasks.task(null, "Buy milk", TaskStatus.DONE, Priority.MEDIUM, null));

        assertEquals(201, controller.handle(post("/api/tasks", body("title", "Buy milk"))).status());
    }

    /** Exploratory case: the em space (U+2003) is whitespace for String.strip()/isBlank() but not for String.trim(). */
    @Test
    void create_titleWithUnicodeWhitespace_isNormalisedTheSameWayItIsValidated() {
        repository.with(Tasks.active(null, "Report"));

        HttpResponse duplicate = controller.handle(post("/api/tasks", body("title", "\u2003report\u2003")));
        assertEquals(409, duplicate.status(), "an em space is whitespace for the controller, so it must be for the service too");

        HttpResponse created = controller.handle(post("/api/tasks", body("title", "\u2003Budget\u2003")));
        assertEquals(201, created.status(), created.body());
        assertEquals("Budget", json(created).get("title").asText());
    }

    /** Contract with the repository: a unique-index violation (lost race) must surface as the same 409 as a failed pre-check. */
    @Test
    @Tag("postfix")
    void create_whenTheDatabaseRejectsTheInsertAsDuplicate_returns409() {
        repository.failSaveWith = new UniqueConstraintViolationException("unique index violated", null);

        HttpResponse response = controller.handle(post("/api/tasks", body("title", "Lost race")));

        assertEquals(409, response.status(), response.body());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
    }

    @Test
    @Tag("postfix")
    void update_whenTheDatabaseRejectsTheUpdateAsDuplicate_returns409() {
        repository.with(Tasks.active(null, "Original"));
        repository.failSaveWith = new UniqueConstraintViolationException("unique index violated", null);

        HttpResponse response = controller.handle(put("/api/tasks/1", body("title", "Renamed")));

        assertEquals(409, response.status(), response.body());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
    }

    // ------------------------------------------------------------------ get

    @Test
    void get_existingTask_returns200() {
        repository.with(Tasks.active(null, "Existing"));

        HttpResponse response = controller.handle(get("/api/tasks/1"));

        assertEquals(200, response.status());
        assertEquals("Existing", json(response).get("title").asText());
    }

    @Test
    void get_missingTask_returns404() {
        HttpResponse response = controller.handle(get("/api/tasks/99"));

        assertEquals(404, response.status());
        assertEquals("TASK_NOT_FOUND", json(response).get("error").asText());
    }

    // ------------------------------------------------------------------ update

    @Test
    void update_replacesFields_trimsTitle_andKeepsPriorityWhenItIsOmitted() {
        Task original = Tasks.task(null, "Old title", TaskStatus.NEW, Priority.HIGH, LocalDate.of(2024, 5, 20));
        original.setDescription("old text");
        repository.with(original);

        HttpResponse response = controller.handle(put("/api/tasks/1",
                body("title", "  New title ", "description", "new text")));

        assertEquals(200, response.status(), response.body());
        JsonNode json = json(response);
        assertEquals("New title", json.get("title").asText());
        assertEquals("new text", json.get("description").asText());
        assertEquals("HIGH", json.get("priority").asText(), "an omitted priority keeps the old value");
        assertTrue(json.get("dueDate").isNull(), "PUT replaces the due date, so an omitted one is cleared");
        assertEquals("New title", repository.stored(1).orElseThrow().getTitle());
    }

    @Test
    void update_keepingTheSameTitle_isNotADuplicateOfItself() {
        repository.with(Tasks.active(null, "Plan sprint"));

        HttpResponse response = controller.handle(put("/api/tasks/1", body("title", "Plan sprint", "description", "details")));

        assertEquals(200, response.status(), response.body());
        assertEquals(1L, repository.lastExistsExcludeId, "the task being edited must be excluded from the title check");
    }

    @Test
    void update_toTitleOfAnotherActiveTask_returns409() {
        repository.with(Tasks.active(null, "Plan sprint"));
        repository.with(Tasks.active(null, "Write report"));

        HttpResponse response = controller.handle(put("/api/tasks/2", body("title", "plan sprint")));

        assertEquals(409, response.status());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"DONE", "CANCELLED"})
    void update_finishedTask_returns409(TaskStatus status) {
        repository.with(Tasks.task(null, "Finished", status, Priority.MEDIUM, null));

        HttpResponse response = controller.handle(put("/api/tasks/1", body("title", "Changed")));

        assertEquals(409, response.status());
        assertEquals("TASK_NOT_MODIFIABLE", json(response).get("error").asText());
        assertEquals("Finished", repository.stored(1).orElseThrow().getTitle());
    }

    @Test
    void update_unchangedPastDueDateIsKept_butANewPastDateIsRejected() {
        repository.with(Tasks.task(null, "Overdue task", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 1)));

        assertEquals(200, controller.handle(put("/api/tasks/1",
                body("title", "Overdue task", "dueDate", "2024-05-01"))).status());
        assertEquals(422, controller.handle(put("/api/tasks/1",
                body("title", "Overdue task", "dueDate", "2024-05-05"))).status());
        assertEquals(200, controller.handle(put("/api/tasks/1",
                body("title", "Overdue task", "dueDate", "2024-05-11"))).status());
    }

    @Test
    void update_missingTask_returns404() {
        assertEquals(404, controller.handle(put("/api/tasks/5", body("title", "t"))).status());
    }

    // ------------------------------------------------------------------ status transitions

    @ParameterizedTest(name = "{0} -> {1}: HTTP {2}")
    @CsvSource({
            "NEW,NEW,409",
            "NEW,IN_PROGRESS,200",
            "NEW,DONE,409",
            "NEW,CANCELLED,200",
            "IN_PROGRESS,NEW,409",
            "IN_PROGRESS,IN_PROGRESS,409",
            "IN_PROGRESS,DONE,200",
            "IN_PROGRESS,CANCELLED,200",
            "DONE,NEW,409",
            "DONE,IN_PROGRESS,409",
            "DONE,DONE,409",
            "DONE,CANCELLED,409",
            "CANCELLED,NEW,409",
            "CANCELLED,IN_PROGRESS,409",
            "CANCELLED,DONE,409",
            "CANCELLED,CANCELLED,409"
    })
    void changeStatus_followsTheTransitionTable(TaskStatus from, TaskStatus to, int expectedHttpStatus) {
        repository.with(Tasks.task(null, "Task", from, Priority.MEDIUM, null));

        HttpResponse response = controller.handle(patch("/api/tasks/1/status", body("status", to.name())));

        assertEquals(expectedHttpStatus, response.status(), response.body());
        TaskStatus stored = repository.stored(1).orElseThrow().getStatus();
        if (expectedHttpStatus == 200) {
            assertEquals(to, stored);
            assertEquals(to.name(), json(response).get("status").asText());
        } else {
            assertEquals(from, stored, "a rejected transition must not change the task");
            assertEquals("ILLEGAL_STATUS_TRANSITION", json(response).get("error").asText());
        }
    }

    @Test
    void changeStatus_missingTask_returns404() {
        assertEquals(404, controller.handle(patch("/api/tasks/9/status", body("status", "DONE"))).status());
    }

    // ------------------------------------------------------------------ delete

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"NEW", "DONE", "CANCELLED"})
    void delete_taskThatIsNotInProgress_returns204AndRemovesIt(TaskStatus status) {
        repository.with(Tasks.task(null, "Removable", status, Priority.MEDIUM, null));

        HttpResponse response = controller.handle(delete("/api/tasks/1"));

        assertEquals(204, response.status());
        assertTrue(repository.stored(1).isEmpty());
    }

    @Test
    void delete_inProgressTask_returns409AndKeepsIt() {
        repository.with(Tasks.task(null, "Busy", TaskStatus.IN_PROGRESS, Priority.MEDIUM, null));

        HttpResponse response = controller.handle(delete("/api/tasks/1"));

        assertEquals(409, response.status());
        assertEquals("TASK_NOT_DELETABLE", json(response).get("error").asText());
        assertTrue(repository.stored(1).isPresent());
    }

    @Test
    void delete_missingTask_returns404() {
        assertEquals(404, controller.handle(delete("/api/tasks/9")).status());
    }

    // ------------------------------------------------------------------ list, overdue, stats

    @Test
    void list_passesFiltersToRepository_andBuildsThePageFromItsAnswers() {
        repository.pageResult = List.of(
                Tasks.task(10L, "First", TaskStatus.NEW, Priority.HIGH, null),
                Tasks.task(11L, "Second", TaskStatus.NEW, Priority.LOW, null));
        repository.countResult = 7;

        JsonNode json = json(controller.handle(get("/api/tasks?status=NEW&page=1&size=2")));

        assertEquals(TaskStatus.NEW, repository.lastPageStatus);
        assertEquals(1, repository.lastPage);
        assertEquals(2, repository.lastSize);
        assertEquals(2, json.get("items").size());
        assertEquals(7, json.get("total").asLong());
        assertEquals(1, json.get("page").asInt());
        assertEquals(2, json.get("size").asInt());
    }

    @Test
    void overdue_asksTheRepositoryAboutTodayAccordingToTheClock() {
        repository.overdueResult = List.of(Tasks.task(1L, "Late", TaskStatus.NEW, Priority.HIGH, LocalDate.of(2024, 5, 1)));

        HttpResponse response = controller.handle(get("/api/tasks/overdue"));

        assertEquals(200, response.status());
        assertEquals(TestClock.TODAY, repository.lastOverdueDate);
        assertEquals(1, json(response).size());
    }

    @Test
    void stats_fillsMissingStatusesWithZero_andReportsOverdue() {
        repository.countByStatusResult = Map.of(TaskStatus.NEW, 2L, TaskStatus.DONE, 1L);
        repository.overdueCountResult = 1;

        JsonNode json = json(controller.handle(get("/api/tasks/stats")));

        assertEquals(2, json.get("NEW").asLong());
        assertEquals(0, json.get("IN_PROGRESS").asLong());
        assertEquals(1, json.get("DONE").asLong());
        assertEquals(0, json.get("CANCELLED").asLong());
        assertEquals(1, json.get("overdue").asLong());
        assertEquals(TestClock.TODAY, repository.lastOverdueDate);
    }

    // ------------------------------------------------------------------ failures below the service

    @Test
    void brokenRepository_returns500AndDoesNotLeakTheCause() {
        repository.failWith = new IllegalStateException("db down: password=secret");

        HttpResponse response = controller.handle(get("/api/tasks/1"));

        assertEquals(500, response.status());
        assertEquals("INTERNAL_ERROR", json(response).get("error").asText());
        assertFalse(response.body().contains("secret"));
    }
}
