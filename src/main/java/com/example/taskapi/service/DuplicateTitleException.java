package com.example.taskapi.service;

public class DuplicateTitleException extends RuntimeException {
    public DuplicateTitleException(String title) {
        super("An active task with title '" + title + "' already exists");
    }
}
