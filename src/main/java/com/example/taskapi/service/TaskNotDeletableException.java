package com.example.taskapi.service;

import com.example.taskapi.domain.TaskStatus;

public class TaskNotDeletableException extends RuntimeException {
    public TaskNotDeletableException(long id, TaskStatus status) {
        super("Task " + id + " is " + status + " and cannot be deleted");
    }
}
