package com.example.taskapi.support;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;

import java.time.LocalDate;

/** Test data builders. */
public final class Tasks {

    private Tasks() {
    }

    public static Task task(Long id, String title, TaskStatus status, Priority priority, LocalDate dueDate) {
        return new Task(id, title, null, status, priority, dueDate, TestClock.NOW);
    }

    /** A NEW task with MEDIUM priority and no due date. */
    public static Task active(Long id, String title) {
        return task(id, title, TaskStatus.NEW, Priority.MEDIUM, null);
    }
}
