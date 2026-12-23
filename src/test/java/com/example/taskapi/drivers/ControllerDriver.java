package com.example.taskapi.drivers;

import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.web.HttpRequest;
import com.example.taskapi.web.HttpResponse;
import com.example.taskapi.web.TaskController;
import com.fasterxml.jackson.databind.JsonNode;

import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static com.example.taskapi.support.Api.body;
import static com.example.taskapi.support.Api.get;
import static com.example.taskapi.support.Api.json;
import static com.example.taskapi.support.Api.patch;
import static com.example.taskapi.support.Api.post;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRIVER for bottom-up stage B3: stands in for the HTTP adapter. Builds {@link HttpRequest}s,
 * hands them to the real {@link TaskController} (real service, real repository, real database below it)
 * and reads the {@link HttpResponse}s.
 */
public final class ControllerDriver {

    public final ServiceDriver stack;
    public final TaskController controller;

    public ControllerDriver() {
        this(new ServiceDriver());
    }

    public ControllerDriver(Clock clock) {
        this(new ServiceDriver(clock));
    }

    private ControllerDriver(ServiceDriver stack) {
        this.stack = stack;
        this.controller = new TaskController(stack.service);
    }

    public HttpResponse send(HttpRequest request) {
        return controller.handle(request);
    }

    /** POSTs a task, asserts 201 and returns its id. */
    public long create(String title, Object... extraFields) {
        Object[] fields = new Object[2 + extraFields.length];
        fields[0] = "title";
        fields[1] = title;
        System.arraycopy(extraFields, 0, fields, 2, extraFields.length);
        HttpResponse response = send(post("/api/tasks", body(fields)));
        assertEquals(201, response.status(), response.body());
        return json(response).get("id").asLong();
    }

    public void moveTo(long id, TaskStatus... path) {
        for (TaskStatus status : path) {
            HttpResponse response = send(patch("/api/tasks/" + id + "/status", body("status", status.name())));
            assertEquals(200, response.status(), response.body());
        }
    }

    public JsonNode fetch(long id) {
        HttpResponse response = send(get("/api/tasks/" + id));
        assertEquals(200, response.status(), response.body());
        return json(response);
    }

    public List<String> rows(String sql) throws SQLException {
        return stack.db.rows(sql);
    }

    public static List<String> titlesOf(HttpResponse response) {
        assertEquals(200, response.status(), response.body());
        JsonNode node = json(response);
        JsonNode items = node.isArray() ? node : node.get("items");
        List<String> titles = new ArrayList<>();
        items.forEach(item -> titles.add(item.get("title").asText()));
        return titles;
    }
}
