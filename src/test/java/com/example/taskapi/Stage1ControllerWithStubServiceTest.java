package com.example.taskapi;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.service.CreateTaskCommand;
import com.example.taskapi.service.DuplicateTitleException;
import com.example.taskapi.service.IllegalStatusTransitionException;
import com.example.taskapi.service.InvalidDueDateException;
import com.example.taskapi.service.Page;
import com.example.taskapi.service.TaskNotDeletableException;
import com.example.taskapi.service.TaskNotFoundException;
import com.example.taskapi.service.TaskNotModifiableException;
import com.example.taskapi.service.TaskStats;
import com.example.taskapi.service.UpdateTaskCommand;
import com.example.taskapi.stubs.StubTaskService;
import com.example.taskapi.support.Tasks;
import com.example.taskapi.web.HttpResponse;
import com.example.taskapi.web.TaskController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.EnumMap;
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
 * STAGE 1 - the top of the module hierarchy.
 * Real: TaskController. Replaced by a stub: TaskService (and, below it, the repository and the database).
 * Goal: check the HTTP contract - routes, status codes, headers, JSON shape, request validation,
 * exception mapping - and the way the controller calls the service (arguments, number of calls).
 */
@Tag("stage1")
class Stage1ControllerWithStubServiceTest {

    private StubTaskService service;
    private TaskController controller;

    @BeforeEach
    void setUp() {
        service = new StubTaskService();
        controller = new TaskController(service);
    }

    // ------------------------------------------------------------------ POST /api/tasks

    @Test
    void create_validRequest_returns201WithLocationAndTaskBody() {
        service.onCreate = cmd -> Tasks.task(7L, cmd.title(), TaskStatus.NEW, Priority.HIGH, LocalDate.of(2024, 5, 20));

        HttpResponse response = controller.handle(post("/api/tasks",
                body("title", "Write report", "priority", "HIGH", "dueDate", "2024-05-20")));

        assertEquals(201, response.status());
        assertEquals("/api/tasks/7", response.header("Location"));
        assertTrue(response.header("Content-Type").startsWith("application/json"));
        JsonNode json = json(response);
        assertEquals(7, json.get("id").asLong());
        assertEquals("Write report", json.get("title").asText());
        assertEquals("NEW", json.get("status").asText());
        assertEquals("HIGH", json.get("priority").asText());
        assertEquals("2024-05-20", json.get("dueDate").asText());
    }

    @Test
    void create_passesFieldsToServiceUntouched() {
        service.onCreate = cmd -> Tasks.task(1L, "x", TaskStatus.NEW, Priority.MEDIUM, null);

        controller.handle(post("/api/tasks", body(
                "title", "  Buy milk ", "description", "2 liters", "priority", "LOW", "dueDate", "2024-05-31")));

        CreateTaskCommand command = service.lastCreate;
        assertEquals("  Buy milk ", command.title(), "trimming is the service's job: the controller passes the title as is");
        assertEquals("2 liters", command.description());
        assertEquals(Priority.LOW, command.priority());
        assertEquals(LocalDate.of(2024, 5, 31), command.dueDate());
    }

    @Test
    void create_withTitleOnly_passesNullForOptionalFields() {
        service.onCreate = cmd -> Tasks.task(1L, cmd.title(), TaskStatus.NEW, Priority.MEDIUM, null);

        HttpResponse response = controller.handle(post("/api/tasks", body("title", "Minimal")));

        assertEquals(201, response.status());
        assertNull(service.lastCreate.description());
        assertNull(service.lastCreate.priority());
        assertNull(service.lastCreate.dueDate());
    }

    @Test
    void create_malformedJson_returns400AndNeverCallsService() {
        assertValidationError(controller.handle(post("/api/tasks", "{not json")));
        assertEquals(0, service.calls);
    }

    @Test
    void create_withoutBody_returns400() {
        assertValidationError(controller.handle(post("/api/tasks", null)));
        assertEquals(0, service.calls);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void create_blankTitle_returns400AndNeverCallsService(String title) {
        assertValidationError(controller.handle(post("/api/tasks", body("title", title))));
        assertEquals(0, service.calls);
    }

    @Test
    void create_missingTitle_returns400() {
        assertValidationError(controller.handle(post("/api/tasks", body("priority", "LOW"))));
        assertEquals(0, service.calls);
    }

    @Test
    void create_titleIsNotAString_returns400() {
        assertValidationError(controller.handle(post("/api/tasks", body("title", 123))));
    }

    @Test
    void create_titleOf100Characters_isAccepted_101IsRejected() {
        service.onCreate = cmd -> Tasks.task(1L, cmd.title(), TaskStatus.NEW, Priority.MEDIUM, null);

        assertEquals(201, controller.handle(post("/api/tasks", body("title", "x".repeat(100)))).status());
        assertValidationError(controller.handle(post("/api/tasks", body("title", "x".repeat(101)))));
        assertEquals(1, service.calls);
    }

    @Test
    void create_unknownPriority_returns400() {
        assertValidationError(controller.handle(post("/api/tasks", body("title", "t", "priority", "URGENT"))));
    }

    @Test
    void create_dueDateInWrongFormat_returns400() {
        assertValidationError(controller.handle(post("/api/tasks", body("title", "t", "dueDate", "31.12.2026"))));
    }

    @Test
    void create_descriptionLongerThan1000Characters_returns400() {
        assertValidationError(controller.handle(post("/api/tasks", body("title", "t", "description", "d".repeat(1001)))));
    }

    @Test
    void create_reportsAllProblemsAtOnce() {
        HttpResponse response = controller.handle(post("/api/tasks",
                body("title", "", "priority", "URGENT", "dueDate", "tomorrow")));

        assertValidationError(response);
        assertEquals(3, json(response).get("details").size());
    }

    // ------------------------------------------------------------------ GET /api/tasks/{id}

    @Test
    void get_existingTask_returns200() {
        service.onGet = id -> Tasks.task(id, "Existing", TaskStatus.IN_PROGRESS, Priority.LOW, null);

        HttpResponse response = controller.handle(get("/api/tasks/42"));

        assertEquals(200, response.status());
        assertEquals(42, json(response).get("id").asLong());
        assertEquals(42, service.lastId);
    }

    @Test
    void get_whenServiceThrowsNotFound_returns404WithErrorCode() {
        service.onGet = id -> {
            throw new TaskNotFoundException(id);
        };

        HttpResponse response = controller.handle(get("/api/tasks/99"));

        assertEquals(404, response.status());
        assertEquals("TASK_NOT_FOUND", json(response).get("error").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-5", "1.5"})
    void get_invalidId_returns400AndNeverCallsService(String id) {
        assertValidationError(controller.handle(get("/api/tasks/" + id)));
        assertEquals(0, service.calls);
    }

    // ------------------------------------------------------------------ GET /api/tasks

    @Test
    void list_withoutParameters_usesDefaults() {
        service.onList = (status, page, size) -> new Page<>(List.of(), page, size, 0);

        HttpResponse response = controller.handle(get("/api/tasks"));

        assertEquals(200, response.status());
        assertNull(service.lastListStatus);
        assertEquals(0, service.lastListPage);
        assertEquals(20, service.lastListSize);
    }

    @Test
    void list_passesStatusPageAndSizeToService() {
        service.onList = (status, page, size) -> new Page<>(List.of(), page, size, 0);

        controller.handle(get("/api/tasks?status=DONE&page=2&size=5"));

        assertEquals(TaskStatus.DONE, service.lastListStatus);
        assertEquals(2, service.lastListPage);
        assertEquals(5, service.lastListSize);
    }

    @Test
    void list_serializesThePageEnvelope() {
        Task first = Tasks.task(1L, "First", TaskStatus.NEW, Priority.HIGH, null);
        Task second = Tasks.task(2L, "Second", TaskStatus.NEW, Priority.LOW, null);
        service.onList = (status, page, size) -> new Page<>(List.of(first, second), page, size, 12);

        JsonNode json = json(controller.handle(get("/api/tasks?page=1&size=2")));

        assertEquals(2, json.get("items").size());
        assertEquals("First", json.get("items").get(0).get("title").asText());
        assertEquals(1, json.get("page").asInt());
        assertEquals(2, json.get("size").asInt());
        assertEquals(12, json.get("total").asLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=101", "size=abc", "page=-1", "status=UNKNOWN"})
    void list_invalidParameters_return400AndNeverCallService(String query) {
        assertValidationError(controller.handle(get("/api/tasks?" + query)));
        assertEquals(0, service.calls);
    }

    // ------------------------------------------------------------------ PUT /api/tasks/{id}

    @Test
    void update_validRequest_returns200AndPassesCommand() {
        service.onUpdate = (id, cmd) -> Tasks.task(id, cmd.title(), TaskStatus.NEW, Priority.HIGH, null);

        HttpResponse response = controller.handle(put("/api/tasks/3",
                body("title", "New title", "description", "text", "priority", "HIGH", "dueDate", "2024-05-24")));

        assertEquals(200, response.status());
        assertEquals(3, service.lastId);
        UpdateTaskCommand command = service.lastUpdate;
        assertEquals("New title", command.title());
        assertEquals("text", command.description());
        assertEquals(Priority.HIGH, command.priority());
        assertEquals(LocalDate.of(2024, 5, 24), command.dueDate());
    }

    @Test
    void update_withoutTitle_returns400() {
        assertValidationError(controller.handle(put("/api/tasks/3", body("description", "only text"))));
        assertEquals(0, service.calls);
    }

    @Test
    void update_mapsEveryBusinessErrorToItsHttpStatus() {
        assertUpdateFails(new TaskNotFoundException(3), 404, "TASK_NOT_FOUND");
        assertUpdateFails(new DuplicateTitleException("t"), 409, "DUPLICATE_TITLE");
        assertUpdateFails(new TaskNotModifiableException(3, TaskStatus.DONE), 409, "TASK_NOT_MODIFIABLE");
        assertUpdateFails(new InvalidDueDateException(LocalDate.of(2020, 1, 1), LocalDate.of(2024, 5, 11)),
                422, "INVALID_DUE_DATE");
    }

    private void assertUpdateFails(RuntimeException failure, int expectedStatus, String expectedCode) {
        service.onUpdate = (id, cmd) -> {
            throw failure;
        };
        HttpResponse response = controller.handle(put("/api/tasks/3", body("title", "t")));
        assertEquals(expectedStatus, response.status(), expectedCode);
        assertEquals(expectedCode, json(response).get("error").asText());
    }

    // ------------------------------------------------------------------ PATCH /api/tasks/{id}/status

    @Test
    void changeStatus_validRequest_returns200AndPassesIdAndTarget() {
        service.onChangeStatus = (id, target) -> Tasks.task(id, "t", target, Priority.MEDIUM, null);

        HttpResponse response = controller.handle(patch("/api/tasks/5/status", body("status", "IN_PROGRESS")));

        assertEquals(200, response.status());
        assertEquals("IN_PROGRESS", json(response).get("status").asText());
        assertEquals(5, service.lastId);
        assertEquals(TaskStatus.IN_PROGRESS, service.lastTarget);
    }

    @Test
    void changeStatus_whenServiceRejectsTransition_returns409() {
        service.onChangeStatus = (id, target) -> {
            throw new IllegalStatusTransitionException(TaskStatus.DONE, target);
        };

        HttpResponse response = controller.handle(patch("/api/tasks/5/status", body("status", "NEW")));

        assertEquals(409, response.status());
        assertEquals("ILLEGAL_STATUS_TRANSITION", json(response).get("error").asText());
    }

    @Test
    void changeStatus_unknownTask_returns404() {
        service.onChangeStatus = (id, target) -> {
            throw new TaskNotFoundException(id);
        };

        assertEquals(404, controller.handle(patch("/api/tasks/5/status", body("status", "DONE"))).status());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":\"FINISHED\"}", "{\"status\":null}", "{\"status\":5}"})
    void changeStatus_missingOrUnknownStatus_returns400(String requestBody) {
        assertValidationError(controller.handle(patch("/api/tasks/5/status", requestBody)));
        assertEquals(0, service.calls);
    }

    // ------------------------------------------------------------------ DELETE /api/tasks/{id}

    @Test
    void delete_existingTask_returns204WithEmptyBody() {
        service.onDelete = id -> {
        };

        HttpResponse response = controller.handle(delete("/api/tasks/8"));

        assertEquals(204, response.status());
        assertEquals("", response.body());
        assertEquals(8, service.lastId);
    }

    @Test
    void delete_mapsBusinessErrors() {
        service.onDelete = id -> {
            throw new TaskNotFoundException(id);
        };
        assertEquals(404, controller.handle(delete("/api/tasks/8")).status());

        service.onDelete = id -> {
            throw new TaskNotDeletableException(id, TaskStatus.IN_PROGRESS);
        };
        HttpResponse response = controller.handle(delete("/api/tasks/8"));
        assertEquals(409, response.status());
        assertEquals("TASK_NOT_DELETABLE", json(response).get("error").asText());
    }

    // ------------------------------------------------------------------ GET /api/tasks/overdue, /stats

    @Test
    void overdue_returnsJsonArrayOfTasks() {
        service.onOverdue = () -> List.of(
                Tasks.task(1L, "Late one", TaskStatus.NEW, Priority.HIGH, LocalDate.of(2024, 5, 1)),
                Tasks.task(2L, "Late two", TaskStatus.IN_PROGRESS, Priority.LOW, LocalDate.of(2024, 5, 5)));

        HttpResponse response = controller.handle(get("/api/tasks/overdue"));

        assertEquals(200, response.status());
        JsonNode json = json(response);
        assertTrue(json.isArray());
        assertEquals(2, json.size());
        assertEquals("Late one", json.get(0).get("title").asText());
    }

    @Test
    void stats_returnsCountersAndOverdue() {
        Map<TaskStatus, Long> counts = new EnumMap<>(TaskStatus.class);
        counts.put(TaskStatus.NEW, 3L);
        counts.put(TaskStatus.IN_PROGRESS, 1L);
        counts.put(TaskStatus.DONE, 0L);
        counts.put(TaskStatus.CANCELLED, 2L);
        service.onStats = () -> new TaskStats(counts, 1);

        JsonNode json = json(controller.handle(get("/api/tasks/stats")));

        assertEquals(3, json.get("NEW").asLong());
        assertEquals(1, json.get("IN_PROGRESS").asLong());
        assertEquals(0, json.get("DONE").asLong());
        assertEquals(2, json.get("CANCELLED").asLong());
        assertEquals(1, json.get("overdue").asLong());
    }

    // ------------------------------------------------------------------ cross-cutting behaviour

    @Test
    void unexpectedServiceFailure_returns500WithoutLeakingInternals() {
        service.onGet = id -> {
            throw new IllegalStateException("jdbc:h2:mem:secret password=hunter2");
        };

        HttpResponse response = controller.handle(get("/api/tasks/1"));

        assertEquals(500, response.status());
        assertEquals("INTERNAL_ERROR", json(response).get("error").asText());
        assertFalse(response.body().contains("hunter2"));
    }

    @Test
    void unknownRoute_returns404() {
        HttpResponse response = controller.handle(get("/api/projects"));

        assertEquals(404, response.status());
        assertEquals("NOT_FOUND", json(response).get("error").asText());
    }

    @Test
    void wrongMethodOnKnownPath_returns405WithAllowHeader() {
        HttpResponse response = controller.handle(put("/api/tasks", body("title", "t")));

        assertEquals(405, response.status());
        assertEquals("GET, POST", response.header("Allow"));
    }

    @Test
    void trailingSlashIsIgnored() {
        service.onList = (status, page, size) -> new Page<>(List.of(), page, size, 0);

        assertEquals(200, controller.handle(get("/api/tasks/")).status());
    }

    // ------------------------------------------------------------------ helpers

    private static void assertValidationError(HttpResponse response) {
        assertEquals(400, response.status(), response.body());
        JsonNode json = json(response);
        assertEquals("VALIDATION_ERROR", json.get("error").asText());
        assertTrue(json.get("details").isArray() && json.get("details").size() > 0);
    }
}
