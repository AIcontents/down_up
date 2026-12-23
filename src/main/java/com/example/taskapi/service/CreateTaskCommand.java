package com.example.taskapi.service;

import com.example.taskapi.domain.Priority;

import java.time.LocalDate;

/** Raw values as sent by the client: the service trims the title and applies defaults. */
public record CreateTaskCommand(String title, String description, Priority priority, LocalDate dueDate) {
}
