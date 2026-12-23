package com.example.taskapi;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.drivers.RepositoryDriver;
import com.example.taskapi.repository.JdbcTaskRepository;
import com.example.taskapi.repository.RepositoryException;
import com.example.taskapi.repository.UniqueConstraintViolationException;
import com.example.taskapi.support.Parallel;
import com.example.taskapi.support.TestClock;
import com.example.taskapi.support.Tasks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BOTTOM-UP STAGE B1 - the base module.
 * Real: JdbcTaskRepository + the H2 schema. Nothing is stubbed; the modules above are replaced by a DRIVER:
 * the test calls the repository directly (RepositoryDriver) and may also look at the tables bypassing it.
 * Goal: check the repository's own contract and the SQL/schema under it, with inputs wider than what any caller sends today.
 */
@Tag("bottom1")
class Bottom1RepositoryWithDatabaseTest {

    private RepositoryDriver db;
    private JdbcTaskRepository repository;

    @BeforeEach
    void setUp() {
        db = new RepositoryDriver();
        repository = db.repository;
    }

    // ------------------------------------------------------------------ save / findById

    @Test
    void save_insertsARow_andReturnsTheGeneratedId() throws SQLException {
        Task first = db.insertActive("First");
        Task second = db.insertActive("Second");

        assertNotNull(first.getId());
        assertEquals(first.getId() + 1, (long) second.getId());
        assertEquals(List.of("2"), db.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    void findById_returnsEveryFieldExactly() {
        Task saved = repository.save(new Task(null, "Prepare release", "checklist", TaskStatus.IN_PROGRESS,
                Priority.HIGH, LocalDate.of(2024, 5, 20), TestClock.NOW));

        Task loaded = repository.findById(saved.getId()).orElseThrow();

        assertEquals("Prepare release", loaded.getTitle());
        assertEquals("checklist", loaded.getDescription());
        assertEquals(TaskStatus.IN_PROGRESS, loaded.getStatus());
        assertEquals(Priority.HIGH, loaded.getPriority());
        assertEquals(LocalDate.of(2024, 5, 20), loaded.getDueDate());
        assertEquals(TestClock.NOW, loaded.getCreatedAt());
    }

    @Test
    void findById_roundTripsNullDescriptionAndNullDueDate() {
        Task saved = db.insertActive("Bare minimum");

        Task loaded = repository.findById(saved.getId()).orElseThrow();

        assertNull(loaded.getDescription());
        assertNull(loaded.getDueDate());
    }

    @Test
    void findById_ofUnknownId_returnsEmpty() {
        assertTrue(repository.findById(9999).isEmpty());
    }

    @Test
    void save_ofAnExistingTask_updatesTheRowAndKeepsCreatedAt() {
        Task saved = db.insertActive("Draft");
        saved.setTitle("Final");
        saved.setDescription("done and dusted");
        saved.setStatus(TaskStatus.DONE);
        saved.setPriority(Priority.LOW);
        saved.setDueDate(LocalDate.of(2024, 6, 1));
        repository.save(saved);

        Task loaded = repository.findById(saved.getId()).orElseThrow();

        assertEquals("Final", loaded.getTitle());
        assertEquals("done and dusted", loaded.getDescription());
        assertEquals(TaskStatus.DONE, loaded.getStatus());
        assertEquals(Priority.LOW, loaded.getPriority());
        assertEquals(LocalDate.of(2024, 6, 1), loaded.getDueDate());
        assertEquals(TestClock.NOW, loaded.getCreatedAt());
    }

    @Test
    void save_ofATaskWithUnknownId_throwsRepositoryException() {
        Task ghost = Tasks.task(9999L, "Ghost", TaskStatus.NEW, Priority.LOW, null);

        assertThrows(RepositoryException.class, () -> repository.save(ghost));
    }

    @Test
    void enumsAreStoredAsReadableText() throws SQLException {
        db.insert("Readable", TaskStatus.IN_PROGRESS, Priority.HIGH, null);

        assertEquals(List.of("IN_PROGRESS|HIGH"), db.rows("SELECT status, priority FROM tasks"));
    }

    @Test
    void textWithQuotesCyrillicAndSqlLookalikes_roundTripsAndIsNeverExecuted() throws SQLException {
        String title = "Ёжик O'Reilly; DROP TABLE tasks; -- 100%_";
        Task saved = repository.save(new Task(null, title, "д".repeat(1000), TaskStatus.NEW,
                Priority.MEDIUM, null, TestClock.NOW));

        Task loaded = repository.findById(saved.getId()).orElseThrow();

        assertEquals(title, loaded.getTitle());
        assertEquals("д".repeat(1000), loaded.getDescription(), "a description of the maximum length must fit the column");
        assertEquals(List.of("1"), db.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    void title_ofExactly100Characters_isStored_101IsRejectedBySchema() {
        db.insertActive("x".repeat(100));

        assertThrows(RepositoryException.class, () -> db.insertActive("y".repeat(101)));
    }

    @Test
    void schemaRejectsUnknownStatusValues() {
        assertThrows(SQLException.class, () -> db.execute(
                "INSERT INTO tasks (title, status, priority, created_at) VALUES ('x', 'BROKEN', 'LOW', CURRENT_TIMESTAMP)"));
    }

    @Test
    void createdAt_withMillisecondPrecision_survivesTheRoundTrip() {
        Instant createdAt = Instant.parse("2024-05-11T09:00:00.123Z");
        Task saved = repository.save(new Task(null, "Precise", null, TaskStatus.NEW, Priority.LOW, null, createdAt));

        assertEquals(createdAt, repository.findById(saved.getId()).orElseThrow().getCreatedAt());
    }

    // ------------------------------------------------------------------ list, count, overdue, statistics

    @Test
    void findPage_isOrderedByPriorityThenDueDateThenId() {
        db.insert("A-low", TaskStatus.NEW, Priority.LOW, LocalDate.of(2024, 5, 12));
        db.insert("B-high-late", TaskStatus.NEW, Priority.HIGH, LocalDate.of(2024, 5, 20));
        db.insert("C-medium-no-date", TaskStatus.NEW, Priority.MEDIUM, null);
        db.insert("D-high-soon", TaskStatus.NEW, Priority.HIGH, LocalDate.of(2024, 5, 15));
        db.insert("E-high-no-date", TaskStatus.NEW, Priority.HIGH, null);
        db.insert("F-medium-soon", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 14));

        assertEquals(List.of("D-high-soon", "B-high-late", "E-high-no-date", "F-medium-soon", "C-medium-no-date", "A-low"),
                titles(repository.findPage(null, 0, 20)));
    }

    @Test
    void findPage_filtersByStatus_andPaginates() {
        long[] ids = new long[5];
        for (int i = 0; i < 5; i++) {
            ids[i] = db.insertActive("Task " + (i + 1)).getId();
        }
        finish(ids[1]);
        finish(ids[3]);

        assertEquals(List.of("Task 2", "Task 4"), titles(repository.findPage(TaskStatus.DONE, 0, 10)));
        assertEquals(List.of("Task 5"), titles(repository.findPage(TaskStatus.NEW, 1, 2)));
        assertEquals(List.of("Task 3", "Task 4"), titles(repository.findPage(null, 1, 2)));
    }

    @Test
    void findPage_pageBeyondTheEnd_isEmpty() {
        db.insertActive("Only one");

        assertTrue(repository.findPage(null, 1_000_000, 100).isEmpty());
    }

    @Test
    void count_countsAllTasksOrOnlyTheRequestedStatus() {
        db.insertActive("One");
        db.insertActive("Two");
        finish(db.insertActive("Three").getId());

        assertEquals(3, repository.count(null));
        assertEquals(1, repository.count(TaskStatus.DONE));
        assertEquals(0, repository.count(TaskStatus.CANCELLED));
    }

    @Test
    void findOverdue_isStrictlyBeforeToday_activeOnly_oldestFirst() {
        seedAroundToday();

        assertEquals(List.of("overdue-in-progress", "overdue-yesterday"),
                titles(repository.findOverdue(TestClock.TODAY)));
        assertEquals(2, repository.countOverdue(TestClock.TODAY));
    }

    @Test
    void countByStatus_containsOnlyStatusesThatHaveTasks() {
        db.insertActive("One");
        db.insertActive("Two");
        finish(db.insertActive("Three").getId());

        assertEquals(Map.of(TaskStatus.NEW, 2L, TaskStatus.DONE, 1L), repository.countByStatus());
    }

    /** Found by probing the base module with arguments the controller never sends (defect R4). */
    @ParameterizedTest(name = "page={0}, size={1}")
    @CsvSource({"-1,10", "0,0", "0,-1"})
    void findPage_withInvalidArguments_failsFastWithIllegalArgumentException(int page, int size) {
        db.insertActive("Anything");

        assertThrows(IllegalArgumentException.class, () -> repository.findPage(null, page, size));
    }

    // ------------------------------------------------------------------ title lookup

    @Test
    void existsActiveWithTitle_ignoresCase_inLatinAndCyrillic() {
        db.insertActive("Buy milk");
        db.insertActive("Привет, Мир");

        assertTrue(repository.existsActiveWithTitle("BUY MILK", null));
        assertTrue(repository.existsActiveWithTitle("ПРИВЕТ, МИР", null));
        assertTrue(repository.existsActiveWithTitle("привет, мир", null));
        assertFalse(repository.existsActiveWithTitle("Buy milk 2", null));
    }

    @Test
    void existsActiveWithTitle_ignoresFinishedTasks() {
        db.insert("Archive", TaskStatus.DONE, Priority.MEDIUM, null);
        db.insert("Archive", TaskStatus.CANCELLED, Priority.MEDIUM, null);

        assertFalse(repository.existsActiveWithTitle("archive", null));
    }

    @Test
    void existsActiveWithTitle_canExcludeTheTaskBeingEdited() {
        Task plan = db.insertActive("Plan");
        db.insertActive("Other");

        assertTrue(repository.existsActiveWithTitle("plan", null));
        assertFalse(repository.existsActiveWithTitle("plan", plan.getId()));
        assertTrue(repository.existsActiveWithTitle("other", plan.getId()));
    }

    @Test
    void existsActiveWithTitle_treatsQuotesAndWildcardsLiterally() {
        db.insertActive("O'Reilly 100%_");

        assertTrue(repository.existsActiveWithTitle("o'reilly 100%_", null));
        assertFalse(repository.existsActiveWithTitle("o'reilly 1000", null), "% is not a wildcard");
        assertFalse(repository.existsActiveWithTitle("o_reilly 100%_", null), "_ is not a wildcard");
    }

    // ------------------------------------------------------------------ delete

    @Test
    void deleteById_removesTheRow_andIgnoresUnknownIds() {
        Task task = db.insertActive("Temporary");

        repository.deleteById(task.getId());
        repository.deleteById(9999);

        assertTrue(repository.findById(task.getId()).isEmpty());
    }

    // ------------------------------------------------------------------ uniqueness enforced by the database
    // These three describe the database-level guarantee that was added together with the fix of defect R3.

    @Test
    @Tag("postfix")
    void uniqueIndex_rejectsASecondActiveTaskWithTheSameTitle_ignoringCase() throws SQLException {
        db.insertActive("Buy milk");

        assertThrows(UniqueConstraintViolationException.class, () -> db.insertActive("BUY MILK"));
        assertEquals(List.of("1"), db.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    @Tag("postfix")
    void uniqueIndex_allowsTheSameTitleOnceTheFirstTaskIsFinished() {
        Task first = db.insertActive("Weekly report");
        finish(first.getId());

        db.insertActive("Weekly report");
        db.insert("Weekly report", TaskStatus.CANCELLED, Priority.LOW, null);
    }

    @Test
    @Tag("postfix")
    void uniqueIndex_underConcurrency_admitsExactlyOneActiveTask() throws Exception {
        List<Object> outcomes = Parallel.race(8, () -> db.insertActive("Race for the title"));

        assertEquals(1, Parallel.countOfType(outcomes, Task.class), "exactly one insert may win");
        assertEquals(7, Parallel.countOfType(outcomes, UniqueConstraintViolationException.class));
        assertEquals(List.of("1"), db.rows("SELECT COUNT(*) FROM tasks"));
    }

    // ------------------------------------------------------------------ helpers

    private void finish(long id) {
        Task task = repository.findById(id).orElseThrow();
        task.setStatus(TaskStatus.DONE);
        repository.save(task);
    }

    private static List<String> titles(List<Task> tasks) {
        return tasks.stream().map(Task::getTitle).collect(Collectors.toList());
    }

    /** Tasks around "today" (2024-05-11): two overdue active ones and five that must not count. */
    private void seedAroundToday() {
        db.insert("overdue-yesterday", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 10));
        db.insert("due-today", TaskStatus.NEW, Priority.MEDIUM, TestClock.TODAY);
        db.insert("overdue-in-progress", TaskStatus.IN_PROGRESS, Priority.HIGH, LocalDate.of(2024, 5, 1));
        db.insert("past-but-done", TaskStatus.DONE, Priority.MEDIUM, LocalDate.of(2024, 5, 1));
        db.insert("past-but-cancelled", TaskStatus.CANCELLED, Priority.MEDIUM, LocalDate.of(2024, 5, 1));
        db.insert("future", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 12));
        db.insert("no-due-date", TaskStatus.NEW, Priority.MEDIUM, null);
    }
}
