package com.example.taskapi;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.drivers.ServiceDriver;
import com.example.taskapi.service.DefaultTaskService;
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
import com.example.taskapi.support.Parallel;
import com.example.taskapi.support.SlowCheckRepository;
import com.example.taskapi.support.TestClock;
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
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * BOTTOM-UP STAGE B2 - the service is integrated on top of the tested repository.
 * Real: DefaultTaskService + JdbcTaskRepository + H2. The controller is replaced by a DRIVER:
 * the test calls the service directly (ServiceDriver) and sees domain exceptions, not HTTP codes.
 * Goal: check the service/repository integration (what the rules do to real rows, what the database does to
 * the service's values) and the service's own contract for callers other than the controller.
 */
@Tag("bottom2")
class Bottom2ServiceWithRepositoryTest {

    private ServiceDriver d;
    private DefaultTaskService service;

    @BeforeEach
    void setUp() {
        d = new ServiceDriver();
        service = d.service;
    }

    // ------------------------------------------------------------------ create

    @Test
    void create_withTitleOnly_persistsATaskWithDefaults() throws SQLException {
        Task created = d.create("Write report");

        assertNotNull(created.getId());
        assertEquals(TaskStatus.NEW, created.getStatus());
        assertEquals(Priority.MEDIUM, created.getPriority());
        assertNull(created.getDueDate());
        assertEquals(TestClock.NOW, created.getCreatedAt());
        assertEquals(List.of("Write report|NEW|MEDIUM"), d.db.rows("SELECT title, status, priority FROM tasks"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"  Write report  ", "\u2003Write report\u2003", "\t Write report \n"})
    void create_stripsTheTitle_includingUnicodeWhitespace(String raw) {
        assertEquals("Write report", d.create(raw).getTitle());
    }

    @ParameterizedTest(name = "due {0}: accepted={1}")
    @CsvSource({"2024-05-10,false", "2024-05-11,true", "2024-05-12,true"})
    void create_dueDateBoundary_todayIsAllowed_yesterdayIsNot(LocalDate due, boolean accepted) throws SQLException {
        if (accepted) {
            assertEquals(due, d.create("Report", null, null, due).getDueDate());
        } else {
            assertThrows(InvalidDueDateException.class, () -> d.create("Report", null, null, due));
            assertEquals(List.of("0"), d.db.rows("SELECT COUNT(*) FROM tasks"));
        }
    }

    @Test
    void create_duplicateOfActiveTask_isRejected_ignoringCaseAndSurroundingSpaces() throws SQLException {
        d.create("Buy milk");

        assertThrows(DuplicateTitleException.class, () -> d.create("  buy MILK "));
        assertEquals(List.of("1"), d.db.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    void create_titleDifferingOnlyByUnicodeWhitespaceAndCase_isADuplicate() {
        d.create("Report");

        assertThrows(DuplicateTitleException.class, () -> d.create("\u2003report\u2003"));
    }

    @Test
    void create_sameTitleAsFinishedTask_isAllowed() {
        long id = d.create("Weekly report").getId();
        d.moveTo(id, TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        assertNotNull(d.create("weekly report").getId());
    }

    @Test
    void create_titleOf100VisibleCharactersWithLeadingEmSpace_isStored() {
        Task created = d.create("\u2003" + "x".repeat(100));

        assertEquals("x".repeat(100), created.getTitle());
        assertEquals("x".repeat(100), service.get(created.getId()).getTitle());
    }

    @Test
    void create_titleWithQuotesAndCyrillic_isStoredAndRecognisedAsDuplicate() {
        d.create("O'Reilly: Ёжик");

        assertThrows(DuplicateTitleException.class, () -> d.create("o'reilly: ёжик"));
    }

    @Test
    void create_descriptionOf1000Characters_isStored() {
        Task created = d.create("Long description", "d".repeat(1000), null, null);

        assertEquals("d".repeat(1000), service.get(created.getId()).getDescription());
    }

    /** Found by calling the service the way a non-HTTP caller could (defect R5): its invariants lived only in the controller. */
    @ParameterizedTest(name = "[{index}] blank title")
    @ValueSource(strings = {"", "   ", "\u2003"})
    void create_blankTitle_isRejectedByTheServiceItself(String title) throws SQLException {
        assertThrows(IllegalArgumentException.class, () -> d.create(title));
        assertEquals(List.of("0"), d.db.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    void create_titleLongerThan100Characters_isRejectedByTheServiceItself() throws SQLException {
        assertThrows(IllegalArgumentException.class, () -> d.create("x".repeat(101)));
        assertEquals(List.of("0"), d.db.rows("SELECT COUNT(*) FROM tasks"));
    }

    @Test
    void create_descriptionLongerThan1000Characters_isRejectedByTheServiceItself() {
        assertThrows(IllegalArgumentException.class, () -> d.create("Long", "d".repeat(1001), null, null));
    }

    @Test
    void get_unknownTask_throwsNotFound() {
        assertThrows(TaskNotFoundException.class, () -> service.get(9999));
    }

    // ------------------------------------------------------------------ update

    @Test
    void update_replacesFields_stripsTitle_keepsPriorityWhenOmitted_andClearsAnOmittedDueDate() {
        Task created = d.create("Old title", "old text", Priority.HIGH, LocalDate.of(2024, 5, 20));

        Task updated = service.update(created.getId(), new UpdateTaskCommand("  New title ", "new text", null, null));

        assertEquals("New title", updated.getTitle());
        Task stored = service.get(created.getId());
        assertEquals("New title", stored.getTitle());
        assertEquals("new text", stored.getDescription());
        assertEquals(Priority.HIGH, stored.getPriority());
        assertNull(stored.getDueDate());
    }

    @Test
    void update_keepingTheSameTitle_isNotADuplicateOfItself() {
        long id = d.create("Plan sprint").getId();

        Task updated = service.update(id, new UpdateTaskCommand("Plan sprint", "agenda", null, null));

        assertEquals("agenda", updated.getDescription());
    }

    @Test
    void update_toTitleOfAnotherActiveTask_isRejected() {
        d.create("Plan sprint");
        long other = d.create("Write report").getId();

        assertThrows(DuplicateTitleException.class,
                () -> service.update(other, new UpdateTaskCommand("PLAN SPRINT", null, null, null)));
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"DONE", "CANCELLED"})
    void update_finishedTask_isRejected(TaskStatus finalStatus) {
        long id = d.db.insert("Finished", finalStatus, Priority.MEDIUM, null).getId();

        assertThrows(TaskNotModifiableException.class,
                () -> service.update(id, new UpdateTaskCommand("Changed", null, null, null)));
        assertEquals("Finished", service.get(id).getTitle());
    }

    @Test
    void update_unchangedPastDueDateIsKept_butANewPastDateIsRejected() {
        long id = d.db.insert("Overdue task", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 1)).getId();

        service.update(id, new UpdateTaskCommand("Overdue task", null, null, LocalDate.of(2024, 5, 1)));
        assertThrows(InvalidDueDateException.class,
                () -> service.update(id, new UpdateTaskCommand("Overdue task", null, null, LocalDate.of(2024, 5, 5))));
        service.update(id, new UpdateTaskCommand("Overdue task", null, null, TestClock.TODAY));
    }

    @Test
    void update_blankTitle_isRejectedByTheServiceItself() {
        long id = d.create("Valid").getId();

        assertThrows(IllegalArgumentException.class,
                () -> service.update(id, new UpdateTaskCommand("   ", null, null, null)));
        assertEquals("Valid", service.get(id).getTitle());
    }

    @Test
    void update_unknownTask_throwsNotFound() {
        assertThrows(TaskNotFoundException.class,
                () -> service.update(9999, new UpdateTaskCommand("t", null, null, null)));
    }

    // ------------------------------------------------------------------ status transitions and delete

    @ParameterizedTest(name = "{0} -> {1}: allowed={2}")
    @CsvSource({
            "NEW,NEW,false", "NEW,IN_PROGRESS,true", "NEW,DONE,false", "NEW,CANCELLED,true",
            "IN_PROGRESS,NEW,false", "IN_PROGRESS,IN_PROGRESS,false", "IN_PROGRESS,DONE,true", "IN_PROGRESS,CANCELLED,true",
            "DONE,NEW,false", "DONE,IN_PROGRESS,false", "DONE,DONE,false", "DONE,CANCELLED,false",
            "CANCELLED,NEW,false", "CANCELLED,IN_PROGRESS,false", "CANCELLED,DONE,false", "CANCELLED,CANCELLED,false"
    })
    void changeStatus_followsTheTransitionTable_andPersistsTheResult(TaskStatus from, TaskStatus to, boolean allowed) {
        long id = d.db.insert("Task", from, Priority.MEDIUM, null).getId();

        if (allowed) {
            assertEquals(to, service.changeStatus(id, to).getStatus());
            assertEquals(to, service.get(id).getStatus());
        } else {
            assertThrows(IllegalStatusTransitionException.class, () -> service.changeStatus(id, to));
            assertEquals(from, service.get(id).getStatus(), "a rejected transition must not change the task");
        }
    }

    @Test
    void changeStatus_unknownTask_throwsNotFound() {
        assertThrows(TaskNotFoundException.class, () -> service.changeStatus(9999, TaskStatus.DONE));
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"NEW", "DONE", "CANCELLED"})
    void delete_taskThatIsNotInProgress_removesTheRow(TaskStatus status) {
        long id = d.db.insert("Removable", status, Priority.MEDIUM, null).getId();

        service.delete(id);

        assertThrows(TaskNotFoundException.class, () -> service.get(id));
    }

    @Test
    void delete_inProgressTask_isRejected_andTheRowStays() {
        long id = d.db.insert("Busy", TaskStatus.IN_PROGRESS, Priority.MEDIUM, null).getId();

        assertThrows(TaskNotDeletableException.class, () -> service.delete(id));
        assertEquals("Busy", service.get(id).getTitle());
    }

    @Test
    void delete_unknownTask_throwsNotFound() {
        assertThrows(TaskNotFoundException.class, () -> service.delete(9999));
    }

    // ------------------------------------------------------------------ list, overdue, statistics

    @Test
    void list_isOrderedAndPagedByTheDatabase_andReportsTheTotal() {
        d.create("A-low", null, Priority.LOW, LocalDate.of(2024, 5, 12));
        d.create("B-high-late", null, Priority.HIGH, LocalDate.of(2024, 5, 20));
        d.create("C-medium-no-date", null, Priority.MEDIUM, null);
        d.create("D-high-soon", null, Priority.HIGH, LocalDate.of(2024, 5, 15));
        d.create("E-high-no-date", null, Priority.HIGH, null);
        d.create("F-medium-soon", null, Priority.MEDIUM, LocalDate.of(2024, 5, 14));

        Page<Task> first = service.list(null, 0, 4);
        Page<Task> second = service.list(null, 1, 4);

        assertEquals(List.of("D-high-soon", "B-high-late", "E-high-no-date", "F-medium-soon"), titles(first.items()));
        assertEquals(List.of("C-medium-no-date", "A-low"), titles(second.items()));
        assertEquals(6, first.total());
        assertEquals(1, second.page());
        assertEquals(4, second.size());
    }

    @Test
    void list_filtersByStatus_andCountsOnlyThatStatus() {
        d.create("One");
        long two = d.create("Two").getId();
        d.create("Three");
        d.moveTo(two, TaskStatus.IN_PROGRESS, TaskStatus.DONE);

        Page<Task> done = service.list(TaskStatus.DONE, 0, 10);

        assertEquals(List.of("Two"), titles(done.items()));
        assertEquals(1, done.total());
        assertEquals(2, service.list(TaskStatus.NEW, 0, 10).total());
    }

    /** Defect R4 seen from the service: invalid paging must not reach the database engine. */
    @Test
    void list_withInvalidPaging_isRejectedWithIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class, () -> service.list(null, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> service.list(null, 0, 0));
    }

    @Test
    void overdue_usesTheServiceClock_andTheStrictBoundary() {
        seedAroundToday();

        assertEquals(List.of("overdue-in-progress", "overdue-yesterday"), titles(service.overdue()));
    }

    @Test
    void stats_countsEveryStatus_andTheOverdueTasks() {
        seedAroundToday();

        TaskStats stats = service.stats();

        assertEquals(4L, stats.byStatus().get(TaskStatus.NEW));
        assertEquals(1L, stats.byStatus().get(TaskStatus.IN_PROGRESS));
        assertEquals(1L, stats.byStatus().get(TaskStatus.DONE));
        assertEquals(1L, stats.byStatus().get(TaskStatus.CANCELLED));
        assertEquals(2, stats.overdue());
    }

    @Test
    void stats_onEmptyDatabase_reportZeroForEveryStatus() {
        TaskStats stats = service.stats();

        for (TaskStatus status : TaskStatus.values()) {
            assertEquals(0L, stats.byStatus().get(status), status.name());
        }
        assertEquals(0, stats.overdue());
    }

    // ------------------------------------------------------------------ real clock, parallel callers

    /** A frozen clock hides sub-millisecond precision; with the real one the database must give back what the service returned. */
    @Test
    void createdAt_withTheRealClock_isIdenticalOnCreateAndOnLaterRead() {
        ServiceDriver real = new ServiceDriver(Clock.systemUTC());

        Task created = real.create("Real clock");

        assertEquals(created.getCreatedAt(), real.service.get(created.getId()).getCreatedAt());
    }

    @Test
    void concurrentCreates_ofTheSameTitle_produceExactlyOneTask() throws Exception {
        // the pause between the title check and the insert makes the race deterministic (see SlowCheckRepository)
        DefaultTaskService racing = new DefaultTaskService(new SlowCheckRepository(d.db.repository), TestClock.FIXED);

        List<Object> outcomes = Parallel.race(8,
                () -> racing.create(new CreateTaskCommand("Race for the title", null, null, null)));

        assertEquals(List.of("1"), d.db.rows("SELECT COUNT(*) FROM tasks"), "only one task may be stored");
        assertEquals(1, Parallel.countOfType(outcomes, Task.class));
        assertEquals(7, Parallel.countOfType(outcomes, DuplicateTitleException.class));
    }

    // ------------------------------------------------------------------ helpers

    private static List<String> titles(List<Task> tasks) {
        return tasks.stream().map(Task::getTitle).collect(Collectors.toList());
    }

    /** Tasks around "today" (2024-05-11): two overdue active ones and five that must not count. */
    private void seedAroundToday() {
        d.db.insert("overdue-yesterday", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 10));
        d.db.insert("due-today", TaskStatus.NEW, Priority.MEDIUM, TestClock.TODAY);
        d.db.insert("overdue-in-progress", TaskStatus.IN_PROGRESS, Priority.HIGH, LocalDate.of(2024, 5, 1));
        d.db.insert("past-but-done", TaskStatus.DONE, Priority.MEDIUM, LocalDate.of(2024, 5, 1));
        d.db.insert("past-but-cancelled", TaskStatus.CANCELLED, Priority.MEDIUM, LocalDate.of(2024, 5, 1));
        d.db.insert("future", TaskStatus.NEW, Priority.MEDIUM, LocalDate.of(2024, 5, 12));
        d.db.insert("no-due-date", TaskStatus.NEW, Priority.MEDIUM, null);
    }
}
