package com.example.taskapi.stubs;

import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.service.CreateTaskCommand;
import com.example.taskapi.service.Page;
import com.example.taskapi.service.TaskService;
import com.example.taskapi.service.TaskStats;
import com.example.taskapi.service.UpdateTaskCommand;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * STUB of the service layer, used on stage 1 while only the controller is real.
 * Every operation returns what the test configured, or fails loudly: reaching an
 * unconfigured operation means the controller called the service when it should not have.
 * The stub also records the arguments it received, so tests can check the controller/service contract.
 */
public final class StubTaskService implements TaskService {

    @FunctionalInterface
    public interface ListHandler {
        Page<Task> apply(TaskStatus status, int page, int size);
    }

    public Function<CreateTaskCommand, Task> onCreate = c -> {
        throw unexpected("create");
    };
    public LongFunction<Task> onGet = id -> {
        throw unexpected("get");
    };
    public BiFunction<Long, UpdateTaskCommand, Task> onUpdate = (id, c) -> {
        throw unexpected("update");
    };
    public BiFunction<Long, TaskStatus, Task> onChangeStatus = (id, s) -> {
        throw unexpected("changeStatus");
    };
    public LongConsumer onDelete = id -> {
        throw unexpected("delete");
    };
    public ListHandler onList = (status, page, size) -> {
        throw unexpected("list");
    };
    public Supplier<List<Task>> onOverdue = () -> {
        throw unexpected("overdue");
    };
    public Supplier<TaskStats> onStats = () -> {
        throw unexpected("stats");
    };

    /** Number of calls that reached the service. */
    public int calls;
    public CreateTaskCommand lastCreate;
    public UpdateTaskCommand lastUpdate;
    public long lastId = -1;
    public TaskStatus lastTarget;
    public TaskStatus lastListStatus;
    public int lastListPage = -1;
    public int lastListSize = -1;

    @Override
    public Task create(CreateTaskCommand command) {
        calls++;
        lastCreate = command;
        return onCreate.apply(command);
    }

    @Override
    public Task get(long id) {
        calls++;
        lastId = id;
        return onGet.apply(id);
    }

    @Override
    public Task update(long id, UpdateTaskCommand command) {
        calls++;
        lastId = id;
        lastUpdate = command;
        return onUpdate.apply(id, command);
    }

    @Override
    public Task changeStatus(long id, TaskStatus target) {
        calls++;
        lastId = id;
        lastTarget = target;
        return onChangeStatus.apply(id, target);
    }

    @Override
    public void delete(long id) {
        calls++;
        lastId = id;
        onDelete.accept(id);
    }

    @Override
    public Page<Task> list(TaskStatus status, int page, int size) {
        calls++;
        lastListStatus = status;
        lastListPage = page;
        lastListSize = size;
        return onList.apply(status, page, size);
    }

    @Override
    public List<Task> overdue() {
        calls++;
        return onOverdue.get();
    }

    @Override
    public TaskStats stats() {
        calls++;
        return onStats.get();
    }

    private static AssertionError unexpected(String operation) {
        return new AssertionError("TaskService." + operation + "() was called, but the test did not expect it");
    }
}
