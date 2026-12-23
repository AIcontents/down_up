package com.example.taskapi;

import com.example.taskapi.drivers.RepositoryDriver;
import com.example.taskapi.drivers.ServiceDriver;
import com.example.taskapi.service.DefaultTaskService;
import com.example.taskapi.support.Parallel;
import com.example.taskapi.support.SlowCheckRepository;
import com.example.taskapi.support.TestClock;
import com.example.taskapi.web.HttpServerAdapter;
import com.example.taskapi.web.TaskController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.example.taskapi.support.Api.body;
import static com.example.taskapi.support.Api.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BOTTOM-UP STAGE B4 - the top of the system: the HTTP adapter joins the tested controller.
 * Real: everything. The driver is a real HTTP client talking to a real socket, i.e. what a user's program would do.
 * Goal: check what only the topmost module can break: bytes, charsets, headers, query strings, parallel connections.
 */
@Tag("bottom4")
class Bottom4HttpEndToEndTest {

    private HttpServerAdapter server;
    private HttpClient client;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        server = new HttpServerAdapter(new TaskController(new ServiceDriver().service), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.port();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void lifecycle_overRealHttp() throws Exception {
        HttpResponse<String> created = send("POST", "/api/tasks", body("title", "Ship it", "priority", "HIGH"));
        assertEquals(201, created.statusCode(), created.body());
        String location = created.headers().firstValue("Location").orElseThrow();
        assertTrue(created.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));

        assertEquals("Ship it", json(send("GET", location, null).body()).get("title").asText());
        assertEquals(200, send("PATCH", location + "/status", body("status", "IN_PROGRESS")).statusCode());
        assertEquals(200, send("PATCH", location + "/status", body("status", "DONE")).statusCode());

        JsonNode list = json(send("GET", "/api/tasks", null).body());
        assertEquals(1, list.get("total").asLong());
        assertEquals("DONE", list.get("items").get(0).get("status").asText());

        HttpResponse<String> deleted = send("DELETE", location, null);
        assertEquals(204, deleted.statusCode());
        assertEquals("", deleted.body());
        assertEquals(404, send("GET", location, null).statusCode());
    }

    @Test
    void cyrillicPayload_survivesTheWire() throws Exception {
        String title = "Подготовить отчёт по тестированию";
        String description = "Проверить кириллицу — ёжик, щука, ЪЫЬ";

        HttpResponse<String> created = send("POST", "/api/tasks", body("title", title, "description", description));
        assertEquals(201, created.statusCode(), created.body());

        HttpResponse<String> read = send("GET", created.headers().firstValue("Location").orElseThrow(), null);
        assertEquals(200, read.statusCode());
        assertEquals(title, json(read.body()).get("title").asText());
        assertEquals(description, json(read.body()).get("description").asText());
        assertTrue(read.headers().firstValue("Content-Type").orElse("").toLowerCase().contains("charset=utf-8"));
    }

    @Test
    void queryString_reachesTheController() throws Exception {
        send("POST", "/api/tasks", body("title", "One"));
        send("POST", "/api/tasks", body("title", "Two"));
        send("POST", "/api/tasks", body("title", "Three"));
        for (String id : new String[]{"1", "2"}) {
            send("PATCH", "/api/tasks/" + id + "/status", body("status", "IN_PROGRESS"));
            send("PATCH", "/api/tasks/" + id + "/status", body("status", "DONE"));
        }

        JsonNode page = json(send("GET", "/api/tasks?status=DONE&size=1", null).body());

        assertEquals(1, page.get("items").size());
        assertEquals(2, page.get("total").asLong());
        assertEquals(1, page.get("size").asInt());
    }

    @Test
    void errors_travelAsStatusCodesWithJsonBodies() throws Exception {
        HttpResponse<String> notFound = send("GET", "/api/tasks/999", null);
        assertEquals(404, notFound.statusCode());
        assertEquals("TASK_NOT_FOUND", json(notFound.body()).get("error").asText());

        HttpResponse<String> malformed = send("POST", "/api/tasks", "{broken");
        assertEquals(400, malformed.statusCode());
        assertEquals("VALIDATION_ERROR", json(malformed.body()).get("error").asText());

        send("POST", "/api/tasks", body("title", "Transitions"));
        HttpResponse<String> illegal = send("PATCH", "/api/tasks/1/status", body("status", "DONE"));
        assertEquals(409, illegal.statusCode());
        assertEquals("ILLEGAL_STATUS_TRANSITION", json(illegal.body()).get("error").asText());
    }

    @Test
    void unsupportedMethod_returns405WithAllowHeader() throws Exception {
        HttpResponse<String> response = send("PUT", "/api/tasks", body("title", "t"));

        assertEquals(405, response.statusCode());
        assertEquals("GET, POST", response.headers().firstValue("Allow").orElse(""));
    }

    @Test
    void unknownPath_returns404() throws Exception {
        assertEquals(404, send("GET", "/api/unknown", null).statusCode());
    }

    @Test
    void parallelConnections_withTheSameTitle_produceOne201AndSevenConflicts() throws Exception {
        // a second server whose repository pauses after the title check: that makes the race deterministic
        try (HttpServerAdapter racing = new HttpServerAdapter(new TaskController(new DefaultTaskService(
                new SlowCheckRepository(new RepositoryDriver().repository), TestClock.FIXED)), 0)) {
            racing.start();
            String racingUrl = "http://127.0.0.1:" + racing.port();

            List<Object> outcomes = Parallel.race(8,
                    () -> send(racingUrl, "POST", "/api/tasks", body("title", "Race for the title")).statusCode());

            assertEquals(1, Parallel.countEqual(outcomes, 201));
            assertEquals(7, Parallel.countEqual(outcomes, 409));
        }
    }

    private HttpResponse<String> send(String method, String path, String requestBody) throws Exception {
        return send(baseUrl, method, path, requestBody);
    }

    private HttpResponse<String> send(String base, String method, String path, String requestBody) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json");
        builder.method(method, requestBody == null
                ? BodyPublishers.noBody()
                : BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8));
        return client.send(builder.build(), BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
