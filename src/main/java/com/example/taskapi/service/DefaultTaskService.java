package com.example.taskapi.service;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.repository.TaskRepository;
import com.example.taskapi.repository.UniqueConstraintViolationException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Business rules of the task manager:
 * <ul>
 *   <li>the title is stripped, not blank, at most 100 characters and unique among ACTIVE tasks (case-insensitive);
 *       the description is at most 1000 characters; callers other than the controller get IllegalArgumentException;</li>
 *   <li>a due date may not be in the past (today is fine);</li>
 *   <li>status transitions: NEW -> IN_PROGRESS | CANCELLED, IN_PROGRESS -> DONE | CANCELLED, DONE and CANCELLED are final;</li>
 *   <li>final tasks cannot be edited, IN_PROGRESS tasks cannot be deleted.</li>
 * </ul>
 */
public final class DefaultTaskService implements TaskService {

    private static final Map<TaskStatus, Set<TaskStatus>> ALLOWED = new EnumMap<>(TaskStatus.class);

    static {
        ALLOWED.put(TaskStatus.NEW, EnumSet.of(TaskStatus.IN_PROGRESS, TaskStatus.CANCELLED));
        ALLOWED.put(TaskStatus.IN_PROGRESS, EnumSet.of(TaskStatus.DONE, TaskStatus.CANCELLED));
        ALLOWED.put(TaskStatus.DONE, EnumSet.noneOf(TaskStatus.class));
        ALLOWED.put(TaskStatus.CANCELLED, EnumSet.noneOf(TaskStatus.class));
    }

    private static final int MAX_TITLE_LENGTH = 100;
    private static final int MAX_DESCRIPTION_LENGTH = 1000;

    private final TaskRepository repository;
    private final Clock clock;

    public DefaultTaskService(TaskRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public Task create(CreateTaskCommand command) {
        String title = normalizeTitle(command.title());
        requireValidDescription(command.description());
        requireNotInPast(command.dueDate(), LocalDate.now(clock));
        if (repository.existsActiveWithTitle(title, null)) {
            throw new DuplicateTitleException(title);
        }
        Priority priority = command.priority() != null ? command.priority() : Priority.MEDIUM;
        // Milliseconds: what we return right after creation must equal what the database hands back later.
        Task task = new Task(null, title, command.description(), TaskStatus.NEW,
                priority, command.dueDate(), clock.instant().truncatedTo(ChronoUnit.MILLIS));
        return saveUniqueTitle(task, title);
    }

    @Override
    public Task get(long id) {
        return load(id);
    }

    @Override
    public Task update(long id, UpdateTaskCommand command) {
        Task task = load(id);
        if (!task.getStatus().isActive()) {
            throw new TaskNotModifiableException(id, task.getStatus());
        }
        String title = normalizeTitle(command.title());
        requireValidDescription(command.description());
        if (command.dueDate() != null && !command.dueDate().equals(task.getDueDate())) {
            requireNotInPast(command.dueDate(), LocalDate.now(clock));
        }
        if (repository.existsActiveWithTitle(title, id)) {
            throw new DuplicateTitleException(title);
        }
        task.setTitle(title);
        task.setDescription(command.description());
        if (command.priority() != null) {
            task.setPriority(command.priority());
        }
        task.setDueDate(command.dueDate());
        return saveUniqueTitle(task, title);
    }

    @Override
    public Task changeStatus(long id, TaskStatus target) {
        Task task = load(id);
        if (!ALLOWED.get(task.getStatus()).contains(target)) {
            throw new IllegalStatusTransitionException(task.getStatus(), target);
        }
        task.setStatus(target);
        return repository.save(task);
    }

    @Override
    public void delete(long id) {
        Task task = load(id);
        if (task.getStatus() == TaskStatus.IN_PROGRESS) {
            throw new TaskNotDeletableException(id, task.getStatus());
        }
        repository.deleteById(id);
    }

    @Override
    public Page<Task> list(TaskStatus status, int page, int size) {
        List<Task> items = repository.findPage(status, page, size);
        long total = repository.count(status);
        return new Page<>(items, page, size, total);
    }

    @Override
    public List<Task> overdue() {
        return repository.findOverdue(LocalDate.now(clock));
    }

    @Override
    public TaskStats stats() {
        Map<TaskStatus, Long> counts = new EnumMap<>(TaskStatus.class);
        for (TaskStatus status : TaskStatus.values()) counts.put(status, 0L);
        counts.putAll(repository.countByStatus());
        long overdue = repository.countOverdue(LocalDate.now(clock));
        return new TaskStats(counts, overdue);
    }

    private Task load(long id) {
        return repository.findById(id).orElseThrow(() -> new TaskNotFoundException(id));
    }

    /** Same definition of "whitespace" as the controller's validation (isBlank/strip), not the narrower String.trim(). */
    private static String normalizeTitle(String raw) {
        String title = raw.strip();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("title must be at most " + MAX_TITLE_LENGTH + " characters");
        }
        return title;
    }

    private static void requireValidDescription(String description) {
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("description must be at most " + MAX_DESCRIPTION_LENGTH + " characters");
        }
    }

    /** The database has the last word on title uniqueness: a lost race is reported exactly like a failed pre-check. */
    private Task saveUniqueTitle(Task task, String title) {
        try {
            return repository.save(task);
        } catch (UniqueConstraintViolationException e) {
            throw new DuplicateTitleException(title);
        }
    }

    private static void requireNotInPast(LocalDate dueDate, LocalDate today) {
        if (dueDate != null && dueDate.isBefore(today)) {
            throw new InvalidDueDateException(dueDate, today);
        }
    }
}
