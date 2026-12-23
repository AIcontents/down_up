package com.example.taskapi.service;

import java.time.LocalDate;

public class InvalidDueDateException extends RuntimeException {
    public InvalidDueDateException(LocalDate dueDate, LocalDate today) {
        super("Due date " + dueDate + " is in the past (today is " + today + ")");
    }
}
