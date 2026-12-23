package com.example.taskapi.domain;

public enum TaskStatus {
    NEW, IN_PROGRESS, DONE, CANCELLED;

    /** Active tasks are the ones that still require work. */
    public boolean isActive() {
        return this == NEW || this == IN_PROGRESS;
    }
}
