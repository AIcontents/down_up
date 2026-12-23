package com.example.taskapi.service;

import com.example.taskapi.domain.Priority;

import java.time.LocalDate;

/** PUT semantics: title is required, description and dueDate are replaced, a missing priority keeps the old one. */
public record UpdateTaskCommand(String title, String description, Priority priority, LocalDate dueDate) {
}
