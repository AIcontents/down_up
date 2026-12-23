package com.example.taskapi.drivers;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.service.CreateTaskCommand;
import com.example.taskapi.service.DefaultTaskService;
import com.example.taskapi.support.TestClock;

import java.time.Clock;
import java.time.LocalDate;

/**
 * DRIVER for bottom-up stage B2: stands in for the controller.
 * Calls the real {@link DefaultTaskService}, which sits on the real repository and database.
 */
public final class ServiceDriver {

    public final RepositoryDriver db = new RepositoryDriver();
    public final DefaultTaskService service;

    public ServiceDriver() {
        this(TestClock.FIXED);
    }

    public ServiceDriver(Clock clock) {
        this.service = new DefaultTaskService(db.repository, clock);
    }

    public Task create(String title) {
        return create(title, null, null, null);
    }

    public Task create(String title, String description, Priority priority, LocalDate dueDate) {
        return service.create(new CreateTaskCommand(title, description, priority, dueDate));
    }

    public void moveTo(long id, TaskStatus... path) {
        for (TaskStatus status : path) {
            service.changeStatus(id, status);
        }
    }
}
