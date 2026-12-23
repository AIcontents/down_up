package com.example.taskapi.service;

import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;

import java.util.List;

public interface TaskService {

    Task create(CreateTaskCommand command);

    Task get(long id);

    Task update(long id, UpdateTaskCommand command);

    Task changeStatus(long id, TaskStatus target);

    void delete(long id);

    Page<Task> list(TaskStatus status, int page, int size);

    List<Task> overdue();

    TaskStats stats();
}
