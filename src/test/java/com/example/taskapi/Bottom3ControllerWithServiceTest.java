package com.example.taskapi;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.drivers.ControllerDriver;
import com.example.taskapi.service.DefaultTaskService;
import com.example.taskapi.support.Parallel;
import com.example.taskapi.support.SlowCheckRepository;
import com.example.taskapi.support.TestClock;
import com.example.taskapi.web.HttpResponse;
import com.example.taskapi.web.TaskController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static com.example.taskapi.drivers.ControllerDriver.titlesOf;
import static com.example.taskapi.support.Api.body;
import static com.example.taskapi.support.Api.delete;
import static com.example.taskapi.support.Api.get;
import static com.example.taskapi.support.Api.json;
import static com.example.taskapi.support.Api.patch;
import static com.example.taskapi.support.Api.post;
import static com.example.taskapi.support.Api.put;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BOTTOM-UP STAGE B3 - the controller is integrated on top of the tested service.
 * Real: TaskController + DefaultTaskService + JdbcTaskRepository + H2. The HTTP adapter is replaced by a DRIVER:
 * the test builds HttpRequest objects and reads HttpResponse objects (ControllerDriver).
 * Goal: check the HTTP contract and the controller/service interface with real modules below it:
 * whatever the controller accepts must be accepted below, whatever fails below must come out as the right status.
 */
@Tag("bottom3")
class Bottom3ControllerWithServiceTest {

    private ControllerDriver d;

    @BeforeEach
    void setUp() {
        d = new ControllerDriver();
    }

    // ------------------------------------------------------------------ POST /api/tasks

    @Test
    void create_returns201WithLocationAndBody_andStoresTheTask() throws SQLException {
        HttpResponse response = d.send(post("/api/tasks",
                body("title", "Write report", "priority", "HIGH", "dueDate", "2024-05-20")));

        assertEquals(201, response.status(), response.body());
        JsonNode json = json(response);
        assertEquals("/api/tasks/" + json.get("id").asLong(), response.header("Location"));
        assertTrue(response.header("Content-Type").startsWith("application/json"));
        assertEquals("Write report", json.get("title").asText());
        assertEquals("NEW", json.get("status").asText());
        assertEquals("HIGH", json.get("priority").asText());
        assertEquals("2024-05-20", json.get("dueDate").asText());
        assertEquals(List.of("Write report|NEW|HIGH|2024-05-20"),
                d.rows("SELECT title, status, priority, due_date FROM tasks"));
    }

    @Test
    void create_withTitleOnly_trimsTheTitle_andAppliesDefaults() {
        JsonNode json = json(d.send(post("/api/tasks", body("title", "  Write report  "))));

        assertEquals("Write report", json.get("title").asText());
        assertEquals("MEDIUM", json.get("priority").asText());
        assertTrue(json.get("dueDate").isNull());
        assertEquals("2024-05-11T09:00:00Z", json.get("createdAt").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   ", "\u2003"})
    void create_blankTitle_returns400AndStoresNothing(String title) throws SQLException {
        assertValidationError(d.send(post("/api/tasks", body("title", title))));
        assertEquals(List.of("0"), d.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    void create_malformedJson_returns400() {
        assertValidationError(d.send(post("/api/tasks", "{not json")));
    }

    @Test
    void create_withoutBody_returns400() {
        assertValidationError(d.send(post("/api/tasks", null)));
    }

    @Test
    void create_missingTitle_returns400() {
        assertValidationError(d.send(post("/api/tasks", body("priority", "LOW"))));
    }

    @Test
    void create_titleIsNotAString_returns400() {
        assertValidationError(d.send(post("/api/tasks", body("title", 123))));
    }

    @Test
    void create_titleOf100Characters_isAccepted_101IsRejected() {
        assertEquals(201, d.send(post("/api/tasks", body("title", "x".repeat(100)))).status());
        assertValidationError(d.send(post("/api/tasks", body("title", "y".repeat(101)))));
    }

    @Test
    void create_descriptionOf1000Characters_isAccepted_1001IsRejected() {
        assertEquals(201, d.send(post("/api/tasks", body("title", "a", "description", "d".repeat(1000)))).status());
        assertValidationError(d.send(post("/api/tasks", body("title", "b", "description", "d".repeat(1001)))));
    }

    @Test
    void create_unknownPriority_returns400() {
        assertValidationError(d.send(post("/api/tasks", body("title", "t", "priority", "URGENT"))));
    }

    @Test
    void create_dueDateInWrongFormat_returns400() {
        assertValidationError(d.send(post("/api/tasks", body("title", "t", "dueDate", "31.12.2024"))));
    }

    @Test
    void create_reportsAllProblemsAtOnce() {
        HttpResponse response = d.send(post("/api/tasks", body("title", "", "priority", "URGENT", "dueDate", "tomorrow")));

        assertValidationError(response);
        assertEquals(3, json(response).get("details").size());
    }

    @ParameterizedTest(name = "due {0} -> HTTP {1}")
    @CsvSource({"2024-05-10,422", "2024-05-11,201", "2024-05-12,201"})
    void create_dueDateBoundary_todayIsAllowed_yesterdayIsNot(String dueDate, int expectedStatus) {
        HttpResponse response = d.send(post("/api/tasks", body("title", "Report", "dueDate", dueDate)));

        assertEquals(expectedStatus, response.status(), response.body());
        if (expectedStatus == 422) {
            assertEquals("INVALID_DUE_DATE", json(response).get("error").asText());
        }
    }

    @Test
    void create_duplicateOfActiveTask_returns409_ignoringCaseAndSurroundingSpaces() {
        d.create("Buy milk");

        HttpResponse response = d.send(post("/api/tasks", body("title", "  buy MILK ")));

        assertEquals(409, response.status());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
    }

    @Test
    void create_sameTitleAsFinishedTask_isAllowed() {
        long id = d.create("Weekly report");
        d.moveTo(id, TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        assertEquals(201, d.send(post("/api/tasks", body("title", "weekly report"))).status());
    }

    /** What the controller accepts, the layers below must accept as well (defect R1: they used different definitions of whitespace). */
    @Test
    void create_titleOf100VisibleCharactersWithLeadingEmSpace_returns201() {
        HttpResponse response = d.send(post("/api/tasks", body("title", "\u2003" + "x".repeat(100))));

        assertEquals(201, response.status(), response.body());
        assertEquals("x".repeat(100), json(response).get("title").asText());
    }

    @Test
    void create_titleDifferingOnlyByEmSpaceAndCase_returns409() {
        d.create("Report");

        assertEquals(409, d.send(post("/api/tasks", body("title", "\u2003report\u2003"))).status());
    }

    // ------------------------------------------------------------------ GET /api/tasks/{id}

    @Test
    void get_existingTask_returns200() {
        long id = d.create("Existing");

        HttpResponse response = d.send(get("/api/tasks/" + id));

        assertEquals(200, response.status());
        assertEquals("Existing", json(response).get("title").asText());
    }

    @Test
    void get_unknownTask_returns404WithErrorCode() {
        HttpResponse response = d.send(get("/api/tasks/99"));

        assertEquals(404, response.status());
        assertEquals("TASK_NOT_FOUND", json(response).get("error").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-5", "1.5"})
    void get_invalidId_returns400(String id) {
        assertValidationError(d.send(get("/api/tasks/" + id)));
    }

    // ------------------------------------------------------------------ GET /api/tasks

    @Test
    void list_withPageAndSize_returnsTheRequestedSlice_andTheTotal() {
        for (int i = 1; i <= 12; i++) {
            d.create("Task " + i);
        }

        HttpResponse response = d.send(get("/api/tasks?page=1&size=5"));

        assertEquals(List.of("Task 6", "Task 7", "Task 8", "Task 9", "Task 10"), titlesOf(response));
        JsonNode json = json(response);
        assertEquals(12, json.get("total").asLong());
        assertEquals(1, json.get("page").asInt());
        assertEquals(5, json.get("size").asInt());
    }

    @Test
    void list_withoutParameters_usesPage0AndSize20() {
        for (int i = 1; i <= 25; i++) {
            d.create("Task " + i);
        }

        JsonNode json = json(d.send(get("/api/tasks")));

        assertEquals(20, json.get("items").size());
        assertEquals(0, json.get("page").asInt());
        assertEquals(20, json.get("size").asInt());
        assertEquals(25, json.get("total").asLong());
    }

    @Test
    void list_isOrderedByPriorityThenDueDateThenId() {
        d.create("A-low", "priority", "LOW", "dueDate", "2024-05-12");
        d.create("B-high-late", "priority", "HIGH", "dueDate", "2024-05-20");
        d.create("C-medium-no-date", "priority", "MEDIUM");
        d.create("D-high-soon", "priority", "HIGH", "dueDate", "2024-05-15");
        d.create("E-high-no-date", "priority", "HIGH");
        d.create("F-medium-soon", "priority", "MEDIUM", "dueDate", "2024-05-14");

        assertEquals(List.of("D-high-soon", "B-high-late", "E-high-no-date", "F-medium-soon", "C-medium-no-date", "A-low"),
                titlesOf(d.send(get("/api/tasks"))));
    }

    @Test
    void list_filtersByStatus() {
        d.create("One");
        long two = d.create("Two");
        d.create("Three");
        d.moveTo(two, TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        HttpResponse response = d.send(get("/api/tasks?status=DONE"));

        assertEquals(List.of("Two"), titlesOf(response));
        assertEquals(1, json(response).get("total").asLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=101", "size=abc", "page=-1", "status=UNKNOWN"})
    void list_invalidParameters_return400(String query) {
        assertValidationError(d.send(get("/api/tasks?" + query)));
    }

    // ------------------------------------------------------------------ PUT /api/tasks/{id}

    @Test
    void update_replacesFields_returns200() {
        long id = d.create("Old title", "priority", "HIGH", "dueDate", "2024-05-20");

        HttpResponse response = d.send(put("/api/tasks/" + id,
                body("title", " New title ", "description", "new text")));

        assertEquals(200, response.status(), response.body());
        JsonNode stored = d.fetch(id);
        assertEquals("New title", stored.get("title").asText());
        assertEquals("new text", stored.get("description").asText());
        assertEquals("HIGH", stored.get("priority").asText());
        assertTrue(stored.get("dueDate").isNull());
    }

    @Test
    void update_keepingTheSameTitle_returns200() {
        long id = d.create("Plan sprint");

        assertEquals(200, d.send(put("/api/tasks/" + id, body("title", "Plan sprint", "description", "agenda"))).status());
    }

    @Test
    void update_toTitleOfAnotherActiveTask_returns409() {
        d.create("Plan sprint");
        long other = d.create("Write report");

        HttpResponse response = d.send(put("/api/tasks/" + other, body("title", "plan sprint")));

        assertEquals(409, response.status());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"DONE", "CANCELLED"})
    void update_finishedTask_returns409(TaskStatus status) {
        long id = d.stack.db.insert("Finished", status, Priority.MEDIUM, null).getId();

        HttpResponse response = d.send(put("/api/tasks/" + id, body("title", "Changed")));

        assertEquals(409, response.status());
        assertEquals("TASK_NOT_MODIFIABLE", json(response).get("error").asText());
    }

    @Test
    void update_toAPastDueDate_returns422() {
        long id = d.create("Report", "dueDate", "2024-05-20");

        assertEquals(422, d.send(put("/api/tasks/" + id, body("title", "Report", "dueDate", "2024-05-05"))).status());
    }

    @Test
    void update_withoutTitle_returns400() {
        long id = d.create("Report");

        assertValidationError(d.send(put("/api/tasks/" + id, body("description", "only text"))));
    }

    @Test
    void update_unknownTask_returns404() {
        assertEquals(404, d.send(put("/api/tasks/5", body("title", "t"))).status());
    }

    // ------------------------------------------------------------------ PATCH /api/tasks/{id}/status, DELETE

    @ParameterizedTest(name = "{0} -> {1}: HTTP {2}")
    @CsvSource({
            "NEW,NEW,409", "NEW,IN_PROGRESS,200", "NEW,DONE,409", "NEW,CANCELLED,200",
            "IN_PROGRESS,NEW,409", "IN_PROGRESS,IN_PROGRESS,409", "IN_PROGRESS,DONE,200", "IN_PROGRESS,CANCELLED,200",
            "DONE,NEW,409", "DONE,IN_PROGRESS,409", "DONE,DONE,409", "DONE,CANCELLED,409",
            "CANCELLED,NEW,409", "CANCELLED,IN_PROGRESS,409", "CANCELLED,DONE,409", "CANCELLED,CANCELLED,409"
    })
    void changeStatus_followsTheTransitionTable(TaskStatus from, TaskStatus to, int expectedHttpStatus) throws SQLException {
        long id = d.stack.db.insert("Task", from, Priority.MEDIUM, null).getId();

        HttpResponse response = d.send(patch("/api/tasks/" + id + "/status", body("status", to.name())));

        assertEquals(expectedHttpStatus, response.status(), response.body());
        TaskStatus expectedStored = expectedHttpStatus == 200 ? to : from;
        assertEquals(List.of(expectedStored.name()), d.rows("SELECT status FROM tasks WHERE id = " + id));
        if (expectedHttpStatus == 409) {
            assertEquals("ILLEGAL_STATUS_TRANSITION", json(response).get("error").asText());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":\"FINISHED\"}", "{\"status\":null}", "{\"status\":5}"})
    void changeStatus_missingOrUnknownStatus_returns400(String requestBody) {
        long id = d.create("Task");

        assertValidationError(d.send(patch("/api/tasks/" + id + "/status", requestBody)));
    }

    @Test
    void delete_newTask_returns204AndRemovesIt() {
        long id = d.create("Removable");

        HttpResponse response = d.send(delete("/api/tasks/" + id));

        assertEquals(204, response.status());
        assertEquals("", response.body());
        assertEquals(404, d.send(get("/api/tasks/" + id)).status());
    }

    @Test
    void delete_inProgressTask_returns409AndKeepsIt() {
        long id = d.create("Busy");
        d.moveTo(id, TaskStatus.IN_PROGRESS);

        HttpResponse response = d.send(delete("/api/tasks/" + id));

        assertEquals(409, response.status());
        assertEquals("TASK_NOT_DELETABLE", json(response).get("error").asText());
        assertEquals(200, d.send(get("/api/tasks/" + id)).status());
    }

    @Test
    void delete_unknownTask_returns404() {
        assertEquals(404, d.send(delete("/api/tasks/9")).status());
    }

    // ------------------------------------------------------------------ overdue, statistics

    @Test
    void overdue_returnsOnlyActiveTasksDueStrictlyBeforeToday() {
        seedAroundToday();

        HttpResponse response = d.send(get("/api/tasks/overdue"));

        assertEquals(List.of("overdue-in-progress", "overdue-yesterday"), titlesOf(response));
    }

    @Test
    void stats_returnsEveryCounter_andOverdue() {
        seedAroundToday();

        JsonNode stats = json(d.send(get("/api/tasks/stats")));

        assertEquals(4, stats.get("NEW").asLong());
        assertEquals(1, stats.get("IN_PROGRESS").asLong());
        assertEquals(1, stats.get("DONE").asLong());
        assertEquals(1, stats.get("CANCELLED").asLong());
        assertEquals(2, stats.get("overdue").asLong());
    }

    @Test
    void stats_onEmptyDatabase_reportsZeroForEveryStatus() {
        JsonNode stats = json(d.send(get("/api/tasks/stats")));

        for (TaskStatus status : TaskStatus.values()) {
            assertEquals(0, stats.get(status.name()).asLong(), status.name());
        }
        assertEquals(0, stats.get("overdue").asLong());
    }

    // ------------------------------------------------------------------ routing and failures

    @Test
    void unknownRoute_returns404() {
        HttpResponse response = d.send(get("/api/projects"));

        assertEquals(404, response.status());
        assertEquals("NOT_FOUND", json(response).get("error").asText());
    }

    @Test
    void wrongMethodOnKnownPath_returns405WithAllowHeader() {
        HttpResponse response = d.send(put("/api/tasks", body("title", "t")));

        assertEquals(405, response.status());
        assertEquals("GET, POST", response.header("Allow"));
    }

    @Test
    void trailingSlashIsIgnored() {
        assertEquals(200, d.send(get("/api/tasks/")).status());
    }

    /** A real failure instead of a stub: the table is dropped under the running application. */
    @Test
    void whenTheDatabaseIsBroken_returns500WithoutLeakingSqlDetails() throws SQLException {
        long id = d.create("Soon orphaned");
        d.stack.db.execute("DROP TABLE tasks");

        HttpResponse response = d.send(get("/api/tasks/" + id));

        assertEquals(500, response.status());
        assertEquals("INTERNAL_ERROR", json(response).get("error").asText());
        assertFalse(response.body().toLowerCase().contains("sql"));
        assertFalse(response.body().toLowerCase().contains("tasks"));
    }

    // ------------------------------------------------------------------ real clock, parallel callers

    @Test
    void createdAt_withTheRealClock_isTheSameInTheCreateResponseAndInLaterReads() {
        ControllerDriver real = new ControllerDriver(Clock.systemUTC());

        HttpResponse created = real.send(post("/api/tasks", body("title", "Real clock")));

        assertEquals(201, created.status(), created.body());
        long id = json(created).get("id").asLong();
        assertEquals(json(created).get("createdAt").asText(), real.fetch(id).get("createdAt").asText());
    }

    @Test
    void concurrentPosts_ofTheSameTitle_produceOne201AndSevenConflicts() throws Exception {
        // the pause between the title check and the insert makes the race deterministic (see SlowCheckRepository)
        TaskController racing = new TaskController(
                new DefaultTaskService(new SlowCheckRepository(d.stack.db.repository), TestClock.FIXED));

        List<Object> outcomes = Parallel.race(8,
                () -> racing.handle(post("/api/tasks", body("title", "Race for the title"))).status());

        assertEquals(1, Parallel.countEqual(outcomes, 201));
        assertEquals(7, Parallel.countEqual(outcomes, 409));
        assertEquals(List.of("1"), d.rows("SELECT COUNT(*) FROM tasks"));
    }

    // ------------------------------------------------------------------ helpers

    private static void assertValidationError(HttpResponse response) {
        assertEquals(400, response.status(), response.body());
        JsonNode json = json(response);
        assertEquals("VALIDATION_ERROR", json.get("error").asText());
        assertTrue(json.get("details").isArray() && json.get("details").size() > 0);
    }

    /** Tasks around "today" (2024-05-11): two overdue active ones and five that must not count. */
    private void seedAroundToday() {
        d.stack.db.insert("overdue-yesterday", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 10));
        d.stack.db.insert("due-today", TaskStatus.NEW, Priority.MEDIUM, TestClock.TODAY);
        d.stack.db.insert("overdue-in-progress", TaskStatus.IN_PROGRESS, Priority.HIGH, LocalDate.of(2024, 5, 1));
        d.stack.db.insert("past-but-done", TaskStatus.DONE, Priority.MEDIUM, LocalDate.of(2024, 5, 1));
        d.stack.db.insert("past-but-cancelled", TaskStatus.CANCELLED, Priority.MEDIUM, LocalDate.of(2024, 5, 1));
        d.stack.db.insert("future", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 12));
        d.stack.db.insert("no-due-date", TaskStatus.NEW, Priority.MEDIUM, null);
    }
}
