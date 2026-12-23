package com.example.taskapi.repository;

/** A unique constraint of the database was violated (SQLSTATE 23505), e.g. two active tasks with the same title. */
public class UniqueConstraintViolationException extends RepositoryException {
    public UniqueConstraintViolationException(String message, Throwable cause) {
        super(message, cause);
    }
}
