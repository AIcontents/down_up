package com.example.taskapi.support;

import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.repository.TaskRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Makes a check-then-act race deterministic: after the title check it pauses, so every parallel caller
 * finishes its check before any of them inserts. Without the pause the window is microseconds wide, and a warm JVM
 * on one CPU simply runs the callers one after another - the race hides and the test passes on broken code.
 */
public final class SlowCheckRepository implements TaskRepository {

    private final TaskRepository delegate;
    private final long pauseMillis;

    public SlowCheckRepository(TaskRepository delegate) {
        this(delegate, 150);
    }

    public SlowCheckRepository(TaskRepository delegate, long pauseMillis) {
        this.delegate = delegate;
        this.pauseMillis = pauseMillis;
    }

    @Override
    public boolean existsActiveWithTitle(String title, Long excludeId) {
        boolean exists = delegate.existsActiveWithTitle(title, excludeId);
        try {
            Thread.sleep(pauseMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return exists;
    }

    @Override
    public Task save(Task task) {
        return delegate.save(task);
    }

    @Override
    public Optional<Task> findById(long id) {
        return delegate.findById(id);
    }

    @Override
    public List<Task> findPage(TaskStatus statusOrNull, int page, int size) {
        return delegate.findPage(statusOrNull, page, size);
    }

    @Override
    public long count(TaskStatus statusOrNull) {
        return delegate.count(statusOrNull);
    }

    @Override
    public List<Task> findOverdue(LocalDate today) {
        return delegate.findOverdue(today);
    }

    @Override
    public long countOverdue(LocalDate today) {
        return delegate.countOverdue(today);
    }

    @Override
    public Map<TaskStatus, Long> countByStatus() {
        return delegate.countByStatus();
    }

    @Override
    public void deleteById(long id) {
        delegate.deleteById(id);
    }
}
