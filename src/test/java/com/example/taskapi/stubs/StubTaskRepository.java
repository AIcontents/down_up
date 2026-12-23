package com.example.taskapi.stubs;

import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.repository.TaskRepository;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * STUB of the repository layer, used on stage 2 while the service is real but the database is not yet connected.
 * <ul>
 *   <li>single-task operations (save / findById / delete / title check) work on a small in-memory map and,
 *       like a real database, hand out copies, so changing a loaded task does nothing until it is saved;</li>
 *   <li>list, count, overdue and statistics return canned answers set by the test (the real SQL is stage 3's business);</li>
 *   <li>the arguments received from the service are recorded.</li>
 * </ul>
 */
public final class StubTaskRepository implements TaskRepository {

    private final Map<Long, Task> store = new LinkedHashMap<>();
    private long sequence = 0;
    private int saveCount = 0;

    // canned answers
    public List<Task> pageResult = List.of();
    public long countResult = 0;
    public List<Task> overdueResult = List.of();
    public long overdueCountResult = 0;
    public Map<TaskStatus, Long> countByStatusResult = Map.of();
    /** When set, every repository call throws it (simulates a broken database). */
    public RuntimeException failWith;
    /** When set, only save() throws it (simulates the database rejecting an insert). */
    public RuntimeException failSaveWith;

    // recorded arguments
    public String lastExistsTitle;
    public Long lastExistsExcludeId;
    public TaskStatus lastPageStatus;
    public int lastPage = -1;
    public int lastSize = -1;
    public LocalDate lastOverdueDate;

    /** Seeds a task without going through {@link #save(Task)} (a null id gets the next free one). */
    public StubTaskRepository with(Task task) {
        Task copy = task.copy();
        if (copy.getId() == null) {
            copy.setId(++sequence);
        } else {
            sequence = Math.max(sequence, copy.getId());
        }
        store.put(copy.getId(), copy);
        return this;
    }

    public Optional<Task> stored(long id) {
        return Optional.ofNullable(store.get(id)).map(Task::copy);
    }

    public int saveCount() {
        return saveCount;
    }

    @Override
    public Task save(Task task) {
        failIfBroken();
        if (failSaveWith != null) {
            throw failSaveWith;
        }
        saveCount++;
        Task copy = task.copy();
        if (copy.getId() == null) {
            copy.setId(++sequence);
        }
        store.put(copy.getId(), copy);
        return copy.copy();
    }

    @Override
    public Optional<Task> findById(long id) {
        failIfBroken();
        return stored(id);
    }

    @Override
    public List<Task> findPage(TaskStatus statusOrNull, int page, int size) {
        failIfBroken();
        lastPageStatus = statusOrNull;
        lastPage = page;
        lastSize = size;
        return pageResult;
    }

    @Override
    public long count(TaskStatus statusOrNull) {
        failIfBroken();
        return countResult;
    }

    @Override
    public List<Task> findOverdue(LocalDate today) {
        failIfBroken();
        lastOverdueDate = today;
        return overdueResult;
    }

    @Override
    public long countOverdue(LocalDate today) {
        failIfBroken();
        lastOverdueDate = today;
        return overdueCountResult;
    }

    @Override
    public Map<TaskStatus, Long> countByStatus() {
        failIfBroken();
        return countByStatusResult;
    }

    @Override
    public boolean existsActiveWithTitle(String title, Long excludeId) {
        failIfBroken();
        lastExistsTitle = title;
        lastExistsExcludeId = excludeId;
        return store.values().stream().anyMatch(task ->
                task.getStatus().isActive()
                        && task.getTitle().equalsIgnoreCase(title)
                        && (excludeId == null || !excludeId.equals(task.getId())));
    }

    @Override
    public void deleteById(long id) {
        failIfBroken();
        store.remove(id);
    }

    private void failIfBroken() {
        if (failWith != null) {
            throw failWith;
        }
    }
}
