package com.example.taskapi.service;

import com.example.taskapi.domain.TaskStatus;

public class IllegalStatusTransitionException extends RuntimeException {
    public IllegalStatusTransitionException(TaskStatus from, TaskStatus to) {
        super("Transition " + from + " -> " + to + " is not allowed");
    }
}
