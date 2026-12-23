package com.example.taskapi.service;

import com.example.taskapi.domain.TaskStatus;

import java.util.Map;

public record TaskStats(Map<TaskStatus, Long> byStatus, long overdue) {
}
