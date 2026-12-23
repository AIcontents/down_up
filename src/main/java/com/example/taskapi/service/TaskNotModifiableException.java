package com.example.taskapi.service;

import com.example.taskapi.domain.TaskStatus;

public class TaskNotModifiableException extends RuntimeException {
    public TaskNotModifiableException(long id, TaskStatus status) {
        super("Task " + id + " is " + status + " and cannot be modified");
    }
}
