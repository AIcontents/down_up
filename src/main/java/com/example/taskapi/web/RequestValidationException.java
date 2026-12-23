package com.example.taskapi.web;

import java.util.List;

/** The request is syntactically wrong (400): malformed JSON, missing or invalid fields, bad parameters. */
public class RequestValidationException extends RuntimeException {

    private final List<String> details;

    public RequestValidationException(List<String> details) {
        super("Request validation failed");
        this.details = List.copyOf(details);
    }

    public List<String> details() {
        return details;
    }
}
