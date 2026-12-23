package com.example.taskapi.repository;

import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface TaskRepository {

    /**
     * Inserts a task without id (returns a copy with the generated id) or updates an existing one.
     *
     * @throws UniqueConstraintViolationException if another active task already has the same title (case-insensitive)
     */
    Task save(Task task);

    Optional<Task> findById(long id);

    /**
     * Order: priority HIGH > MEDIUM > LOW, then due date (tasks without a date last), then id.
     *
     * @throws IllegalArgumentException if {@code page < 0} or {@code size < 1}
     */
    List<Task> findPage(TaskStatus statusOrNull, int page, int size);

    long count(TaskStatus statusOrNull);

    /** Active tasks whose due date is strictly before {@code today}, oldest first. */
    List<Task> findOverdue(LocalDate today);

    long countOverdue(LocalDate today);

    /** Only statuses that have at least one task are present in the result. */
    Map<TaskStatus, Long> countByStatus();

    /** Case-insensitive title check among active tasks, optionally ignoring one task (the one being edited). */
    boolean existsActiveWithTitle(String title, Long excludeId);

    void deleteById(long id);
}
