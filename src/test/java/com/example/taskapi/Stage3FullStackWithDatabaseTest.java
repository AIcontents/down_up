package com.example.taskapi;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.repository.Database;
import com.example.taskapi.repository.JdbcTaskRepository;
import com.example.taskapi.service.DefaultTaskService;
import com.example.taskapi.support.SlowCheckRepository;
import com.example.taskapi.support.TestClock;
import com.example.taskapi.support.Tasks;
import com.example.taskapi.web.HttpResponse;
import com.example.taskapi.web.TaskController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.example.taskapi.support.Api.body;
import static com.example.taskapi.support.Api.delete;
import static com.example.taskapi.support.Api.get;
import static com.example.taskapi.support.Api.json;
import static com.example.taskapi.support.Api.patch;
import static com.example.taskapi.support.Api.post;
import static com.example.taskapi.support.Api.put;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * STAGE 3 - the whole vertical: the stubs are gone.
 * Real: TaskController + DefaultTaskService + JdbcTaskRepository + H2 database (a fresh in-memory database per test).
 * The controller is still called in-process (no sockets), the way MockMvc does it in Spring.
 * Goal: check everything that only a real database can tell: SQL, mapping, constraints, ordering, paging, counting.
 */
@Tag("stage3")
class Stage3FullStackWithDatabaseTest {

    private DataSource dataSource;
    private JdbcTaskRepository repository;
    private TaskController controller;

    @BeforeEach
    void setUp() {
        dataSource = Database.inMemory("stage3_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new JdbcTaskRepository(dataSource);
        controller = new TaskController(new DefaultTaskService(repository, TestClock.FIXED));
    }

    // ------------------------------------------------------------------ scenarios

    @Test
    void lifecycle_createReadUpdateChangeStatusDelete() {
        long id = createTask("Prepare release", "priority", "HIGH", "dueDate", "2024-05-20");

        JsonNode read = fetch(id);
        assertEquals("Prepare release", read.get("title").asText());
        assertEquals("HIGH", read.get("priority").asText());
        assertEquals("2024-05-20", read.get("dueDate").asText());

        HttpResponse updated = controller.handle(put("/api/tasks/" + id,
                body("title", "Prepare the release", "description", "checklist attached")));
        assertEquals(200, updated.status(), updated.body());
        assertEquals("Prepare the release", fetch(id).get("title").asText());
        assertEquals("checklist attached", fetch(id).get("description").asText());

        moveTo(id, TaskStatus.IN_PROGRESS, TaskStatus.DONE);
        assertEquals("DONE", fetch(id).get("status").asText());

        assertEquals(204, controller.handle(delete("/api/tasks/" + id)).status());
        assertEquals(404, controller.handle(get("/api/tasks/" + id)).status());
    }

    @Test
    void create_storesTrimmedTitle_defaults_andEnumsAsText() throws SQLException {
        createTask("  Write report  ");

        assertEquals(List.of("Write report|NEW|MEDIUM"), rows("SELECT title, status, priority FROM tasks"));
    }

    @Test
    void create_cyrillicTextRoundTrips() {
        long id = createTask("Подготовить отчёт по тестированию", "description", "Проверить кириллицу — ёжик");

        JsonNode task = fetch(id);
        assertEquals("Подготовить отчёт по тестированию", task.get("title").asText());
        assertEquals("Проверить кириллицу — ёжик", task.get("description").asText());
    }

    @Test
    void create_titleWithApostrophe_isStoredAndRecognisedAsDuplicate() {
        long id = createTask("O'Reilly: Learning Java");

        assertEquals("O'Reilly: Learning Java", fetch(id).get("title").asText());
        HttpResponse duplicate = controller.handle(post("/api/tasks", body("title", "o'reilly: learning java")));
        assertEquals(409, duplicate.status(), duplicate.body());
    }

    @Test
    void create_duplicateTitle_isDetectedIgnoringCase() {
        createTask("Buy milk");

        HttpResponse response = controller.handle(post("/api/tasks", body("title", "BUY MILK")));

        assertEquals(409, response.status(), response.body());
        assertEquals("DUPLICATE_TITLE", json(response).get("error").asText());
    }

    @Test
    void create_sameTitleAsFinishedTask_isAllowed() {
        long first = createTask("Weekly report");
        moveTo(first, TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        HttpResponse response = controller.handle(post("/api/tasks", body("title", "weekly report")));

        assertEquals(201, response.status(), response.body());
    }

    @Test
    void update_keepingOwnTitle_isNotADuplicate() {
        long id = createTask("Plan sprint");

        HttpResponse response = controller.handle(put("/api/tasks/" + id,
                body("title", "Plan sprint", "description", "agenda")));

        assertEquals(200, response.status(), response.body());
    }

    @Test
    void create_descriptionOfMaximumLength_isPersisted() {
        String description = "d".repeat(1000);

        long id = createTask("Long description", "description", description);

        assertEquals(description, fetch(id).get("description").asText());
    }

    @Test
    void list_isOrderedByPriorityThenDueDateThenId() {
        createTask("A-low", "priority", "LOW", "dueDate", "2024-05-12");
        createTask("B-high-late", "priority", "HIGH", "dueDate", "2024-05-20");
        createTask("C-medium-no-date", "priority", "MEDIUM");
        createTask("D-high-soon", "priority", "HIGH", "dueDate", "2024-05-15");
        createTask("E-high-no-date", "priority", "HIGH");
        createTask("F-medium-soon", "priority", "MEDIUM", "dueDate", "2024-05-14");

        List<String> titles = titlesOf(controller.handle(get("/api/tasks")));

        assertEquals(List.of("D-high-soon", "B-high-late", "E-high-no-date",
                "F-medium-soon", "C-medium-no-date", "A-low"), titles);
    }

    @Test
    void list_filtersByStatusAndPaginates() {
        long[] ids = new long[5];
        for (int i = 0; i < 5; i++) {
            ids[i] = createTask("Task " + (i + 1));
        }
        moveTo(ids[1], TaskStatus.IN_PROGRESS, TaskStatus.DONE);
        moveTo(ids[3], TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        JsonNode done = json(controller.handle(get("/api/tasks?status=DONE")));
        assertEquals(2, done.get("total").asLong());
        assertEquals(List.of("Task 2", "Task 4"), titlesOf(done));

        JsonNode secondPageOfNew = json(controller.handle(get("/api/tasks?status=NEW&page=1&size=2")));
        assertEquals(3, secondPageOfNew.get("total").asLong());
        assertEquals(List.of("Task 5"), titlesOf(secondPageOfNew));

        JsonNode everything = json(controller.handle(get("/api/tasks?size=2&page=1")));
        assertEquals(5, everything.get("total").asLong());
        assertEquals(List.of("Task 3", "Task 4"), titlesOf(everything));
    }

    @Test
    void overdue_containsOnlyActiveTasksDueStrictlyBeforeToday() {
        seedMixedTasks();

        List<String> titles = titlesOf(controller.handle(get("/api/tasks/overdue")));

        assertEquals(List.of("overdue-in-progress", "overdue-yesterday"), titles);
    }

    @Test
    void stats_countsEveryStatusAndTheOverdueTasks() {
        seedMixedTasks();

        JsonNode stats = json(controller.handle(get("/api/tasks/stats")));

        assertEquals(4, stats.get("NEW").asLong());
        assertEquals(1, stats.get("IN_PROGRESS").asLong());
        assertEquals(1, stats.get("DONE").asLong());
        assertEquals(1, stats.get("CANCELLED").asLong());
        assertEquals(2, stats.get("overdue").asLong());
    }

    @Test
    void stats_onEmptyDatabase_reportsZeroForEveryStatus() {
        JsonNode stats = json(controller.handle(get("/api/tasks/stats")));

        for (TaskStatus status : TaskStatus.values()) {
            assertEquals(0, stats.get(status.name()).asLong(), status.name());
        }
        assertEquals(0, stats.get("overdue").asLong());
    }

    @Test
    void illegalTransition_returns409_andLeavesTheStoredStatusUntouched() throws SQLException {
        long id = createTask("Finish me");
        moveTo(id, TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        HttpResponse response = controller.handle(patch("/api/tasks/" + id + "/status", body("status", "IN_PROGRESS")));

        assertEquals(409, response.status());
        assertEquals(List.of("DONE"), rows("SELECT status FROM tasks WHERE id = " + id));
    }

    @Test
    void delete_inProgressTask_isRejected_andTheRowStays() throws SQLException {
        long id = createTask("Busy task");
        moveTo(id, TaskStatus.IN_PROGRESS);

        HttpResponse response = controller.handle(delete("/api/tasks/" + id));

        assertEquals(409, response.status());
        assertEquals(1, rows("SELECT id FROM tasks WHERE id = " + id).size());
    }

    @Test
    void createdAt_comesFromTheClockAndSurvivesTheDatabase() {
        long id = createTask("Timestamped");

        assertEquals("2024-05-11T09:00:00Z", fetch(id).get("createdAt").asText());
    }

    @Test
    void identifiers_areGeneratedByTheDatabase() {
        long first = createTask("First");
        long second = createTask("Second");

        assertTrue(first >= 1);
        assertEquals(first + 1, second);
    }

    // ------------------------------------------------------------------ exploratory cases

    /** 100 visible characters plus a leading em space: the controller accepts it, so the database must accept it too. */
    @Test
    void create_titleOf100VisibleCharactersWithLeadingUnicodeSpace_isStored() {
        HttpResponse response = controller.handle(post("/api/tasks", body("title", "\u2003" + "x".repeat(100))));

        assertEquals(201, response.status(), response.body());
        assertEquals("x".repeat(100), json(response).get("title").asText());
    }

    /** Every other test uses a frozen clock; a real clock has sub-millisecond precision that the database may not keep. */
    @Test
    void createdAt_withTheRealClock_isIdenticalInTheCreateResponseAndInLaterReads() {
        TaskController realClock = new TaskController(new DefaultTaskService(repository, Clock.systemUTC()));

        HttpResponse created = realClock.handle(post("/api/tasks", body("title", "Real clock")));
        assertEquals(201, created.status(), created.body());
        String atCreation = json(created).get("createdAt").asText();
        long id = json(created).get("id").asLong();

        String later = json(realClock.handle(get("/api/tasks/" + id))).get("createdAt").asText();
        assertEquals(atCreation, later);
    }

    /** Check-then-insert is not atomic: parallel requests with the same title must still produce exactly one task. */
    @Test
    void concurrentCreates_ofTheSameTitle_produceExactlyOneTask() throws Exception {
        // the pause between the title check and the insert makes the race deterministic (see SlowCheckRepository)
        TaskController racing = new TaskController(new DefaultTaskService(new SlowCheckRepository(repository), TestClock.FIXED));
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CyclicBarrier startTogether = new CyclicBarrier(threads);
        List<Future<Integer>> statuses = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            statuses.add(pool.submit(() -> {
                startTogether.await();
                return racing.handle(post("/api/tasks", body("title", "Race for the title"))).status();
            }));
        }
        int created = 0;
        int conflicts = 0;
        for (Future<Integer> status : statuses) {
            int code = status.get(30, TimeUnit.SECONDS);
            if (code == 201) {
                created++;
            } else if (code == 409) {
                conflicts++;
            }
        }
        pool.shutdownNow();

        assertEquals(List.of("1"), rows("SELECT COUNT(*) FROM tasks"), "only one task may be stored");
        assertEquals(1, created, "exactly one request may win");
        assertEquals(threads - 1, conflicts, "all the others must get 409");
    }

    // ------------------------------------------------------------------ helpers

    /** Active and finished tasks with dates around "today" (2024-05-11); seeded directly through the repository. */
    private void seedMixedTasks() {
        repository.save(Tasks.task(null, "overdue-yesterday", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 10)));
        repository.save(Tasks.task(null, "due-today", TaskStatus.NEW, Priority.MEDIUM, TestClock.TODAY));
        repository.save(Tasks.task(null, "overdue-in-progress", TaskStatus.IN_PROGRESS, Priority.HIGH, LocalDate.of(2024, 5, 1)));
        repository.save(Tasks.task(null, "past-but-done", TaskStatus.DONE, Priority.MEDIUM, LocalDate.of(2024, 5, 1)));
        repository.save(Tasks.task(null, "past-but-cancelled", TaskStatus.CANCELLED, Priority.MEDIUM, LocalDate.of(2024, 5, 1)));
        repository.save(Tasks.task(null, "future", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 12)));
        repository.save(Tasks.task(null, "no-due-date", TaskStatus.NEW, Priority.MEDIUM, null));
    }

    private long createTask(String title, Object... extraFields) {
        Object[] fields = new Object[2 + extraFields.length];
        fields[0] = "title";
        fields[1] = title;
        System.arraycopy(extraFields, 0, fields, 2, extraFields.length);
        HttpResponse response = controller.handle(post("/api/tasks", body(fields)));
        assertEquals(201, response.status(), response.body());
        return json(response).get("id").asLong();
    }

    private void moveTo(long id, TaskStatus... path) {
        for (TaskStatus status : path) {
            HttpResponse response = controller.handle(patch("/api/tasks/" + id + "/status", body("status", status.name())));
            assertEquals(200, response.status(), response.body());
        }
    }

    private JsonNode fetch(long id) {
        HttpResponse response = controller.handle(get("/api/tasks/" + id));
        assertEquals(200, response.status(), response.body());
        return json(response);
    }

    private static List<String> titlesOf(HttpResponse response) {
        assertEquals(200, response.status(), response.body());
        return titlesOf(json(response));
    }

    private static List<String> titlesOf(JsonNode listOrPage) {
        JsonNode items = listOrPage.isArray() ? listOrPage : listOrPage.get("items");
        List<String> titles = new ArrayList<>();
        items.forEach(item -> titles.add(item.get("title").asText()));
        return titles;
    }

    /** Raw SQL straight to the database, bypassing every layer, to see what is really stored. */
    private List<String> rows(String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= columns; i++) {
                    row.append(i > 1 ? "|" : "").append(rs.getString(i));
                }
                rows.add(row.toString());
            }
        }
        return rows;
    }
}
