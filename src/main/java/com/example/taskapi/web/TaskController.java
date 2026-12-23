package com.example.taskapi.web;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.service.CreateTaskCommand;
import com.example.taskapi.service.DuplicateTitleException;
import com.example.taskapi.service.IllegalStatusTransitionException;
import com.example.taskapi.service.InvalidDueDateException;
import com.example.taskapi.service.Page;
import com.example.taskapi.service.TaskNotDeletableException;
import com.example.taskapi.service.TaskNotFoundException;
import com.example.taskapi.service.TaskNotModifiableException;
import com.example.taskapi.service.TaskService;
import com.example.taskapi.service.TaskStats;
import com.example.taskapi.service.UpdateTaskCommand;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * REST controller. Parses requests, validates their syntax (400), calls {@link TaskService} and maps
 * results and exceptions to HTTP responses. It does not know about sockets: {@link HttpServerAdapter}
 * (or a test) simply calls {@link #handle(HttpRequest)}.
 *
 * <pre>
 * POST   /api/tasks               create            -> 201 + Location
 * GET    /api/tasks               list (status, page, size)
 * GET    /api/tasks/{id}          read              -> 200 | 404
 * PUT    /api/tasks/{id}          update            -> 200 | 404 | 409 | 422
 * PATCH  /api/tasks/{id}/status   change status     -> 200 | 404 | 409
 * DELETE /api/tasks/{id}          delete            -> 204 | 404 | 409
 * GET    /api/tasks/overdue       overdue tasks
 * GET    /api/tasks/stats         counters
 * </pre>
 */
public final class TaskController {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_TITLE = 100;
    private static final int MAX_DESCRIPTION = 1000;
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    @FunctionalInterface
    private interface Handler {
        HttpResponse handle(HttpRequest request, Matcher path);
    }

    private record Route(String method, Pattern pattern, Handler handler) {
    }

    private record TaskInput(String title, String description, Priority priority, LocalDate dueDate) {
    }

    private final TaskService service;
    private final List<Route> routes = new ArrayList<>();

    public TaskController(TaskService service) {
        this.service = service;
        route("POST", "/api/tasks", (request, path) -> create(request));
        route("GET", "/api/tasks", (request, path) -> list(request));
        route("GET", "/api/tasks/overdue", (request, path) -> overdue());
        route("GET", "/api/tasks/stats", (request, path) -> stats());
        route("GET", "/api/tasks/([^/]+)", (request, path) -> get(id(path)));
        route("PUT", "/api/tasks/([^/]+)", (request, path) -> update(id(path), request));
        route("DELETE", "/api/tasks/([^/]+)", (request, path) -> delete(id(path)));
        route("PATCH", "/api/tasks/([^/]+)/status", (request, path) -> changeStatus(id(path), request));
    }

    public HttpResponse handle(HttpRequest request) {
        try {
            return dispatch(request);
        } catch (RequestValidationException e) {
            return error(400, "VALIDATION_ERROR", e.getMessage(), e.details());
        } catch (TaskNotFoundException e) {
            return error(404, "TASK_NOT_FOUND", e.getMessage(), null);
        } catch (DuplicateTitleException e) {
            return error(409, "DUPLICATE_TITLE", e.getMessage(), null);
        } catch (IllegalStatusTransitionException e) {
            return error(409, "ILLEGAL_STATUS_TRANSITION", e.getMessage(), null);
        } catch (TaskNotModifiableException e) {
            return error(409, "TASK_NOT_MODIFIABLE", e.getMessage(), null);
        } catch (TaskNotDeletableException e) {
            return error(409, "TASK_NOT_DELETABLE", e.getMessage(), null);
        } catch (InvalidDueDateException e) {
            return error(422, "INVALID_DUE_DATE", e.getMessage(), null);
        } catch (RuntimeException e) {
            return error(500, "INTERNAL_ERROR", "Internal server error", null);
        }
    }

    // ------------------------------------------------------------------ routing

    private void route(String method, String regex, Handler handler) {
        routes.add(new Route(method, Pattern.compile(regex), handler));
    }

    private HttpResponse dispatch(HttpRequest request) {
        String path = request.path().length() > 1 && request.path().endsWith("/")
                ? request.path().substring(0, request.path().length() - 1)
                : request.path();
        Set<String> allowed = new TreeSet<>();
        for (Route route : routes) {
            Matcher matcher = route.pattern().matcher(path);
            if (!matcher.matches()) {
                continue;
            }
            if (route.method().equals(request.method())) {
                return route.handler().handle(request, matcher);
            }
            allowed.add(route.method());
        }
        if (allowed.isEmpty()) {
            return error(404, "NOT_FOUND", "No route for " + request.method() + " " + path, null);
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", HttpResponse.JSON);
        headers.put("Allow", String.join(", ", allowed));
        return new HttpResponse(405, headers,
                errorBody("METHOD_NOT_ALLOWED", "Method " + request.method() + " is not allowed for " + path, null));
    }

    // ------------------------------------------------------------------ handlers

    private HttpResponse create(HttpRequest request) {
        TaskInput input = parseTaskInput(request.body());
        Task saved = service.create(new CreateTaskCommand(
                input.title(), input.description(), input.priority(), input.dueDate()));
        return HttpResponse.created("/api/tasks/" + saved.getId(), toJson(saved));
    }

    private HttpResponse get(long id) {
        return HttpResponse.json(200, toJson(service.get(id)));
    }

    private HttpResponse update(long id, HttpRequest request) {
        TaskInput input = parseTaskInput(request.body());
        Task updated = service.update(id, new UpdateTaskCommand(
                input.title(), input.description(), input.priority(), input.dueDate()));
        return HttpResponse.json(200, toJson(updated));
    }

    private HttpResponse changeStatus(long id, HttpRequest request) {
        JsonNode json = readObject(request.body());
        List<String> problems = new ArrayList<>();
        TaskStatus target = null;
        JsonNode node = json.get("status");
        if (node == null || node.isNull()) {
            problems.add("status: is required");
        } else {
            target = parseEnum(node, TaskStatus.class, "status", problems);
        }
        if (!problems.isEmpty()) {
            throw new RequestValidationException(problems);
        }
        return HttpResponse.json(200, toJson(service.changeStatus(id, target)));
    }

    private HttpResponse delete(long id) {
        service.delete(id);
        return HttpResponse.noContent();
    }

    private HttpResponse list(HttpRequest request) {
        List<String> problems = new ArrayList<>();
        TaskStatus status = null;
        String rawStatus = request.query().get("status");
        if (rawStatus != null) {
            try {
                status = TaskStatus.valueOf(rawStatus);
            } catch (IllegalArgumentException e) {
                problems.add("status: must be one of " + names(TaskStatus.class));
            }
        }
        int page = intParam(request, "page", 0, 0, Integer.MAX_VALUE, problems);
        int size = intParam(request, "size", DEFAULT_SIZE, 1, MAX_SIZE, problems);
        if (!problems.isEmpty()) {
            throw new RequestValidationException(problems);
        }
        Page<Task> result = service.list(status, page, size);

        ObjectNode node = MAPPER.createObjectNode();
        ArrayNode items = node.putArray("items");
        result.items().forEach(task -> items.add(toNode(task)));
        node.put("page", result.page());
        node.put("size", result.size());
        node.put("total", result.total());
        return HttpResponse.json(200, node.toString());
    }

    private HttpResponse overdue() {
        ArrayNode array = MAPPER.createArrayNode();
        service.overdue().forEach(task -> array.add(toNode(task)));
        return HttpResponse.json(200, array.toString());
    }

    private HttpResponse stats() {
        TaskStats stats = service.stats();
        ObjectNode node = MAPPER.createObjectNode();
        stats.byStatus().forEach((status, count) -> node.put(status.name(), count.longValue()));
        node.put("overdue", stats.overdue());
        return HttpResponse.json(200, node.toString());
    }

    // ------------------------------------------------------------------ request parsing

    private static long id(Matcher path) {
        try {
            long id = Long.parseLong(path.group(1));
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // falls through to the validation error
        }
        throw new RequestValidationException(List.of("id: must be a positive integer"));
    }

    private static JsonNode readObject(String body) {
        if (body == null || body.isBlank()) {
            throw new RequestValidationException(List.of("body: request body is required"));
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw new RequestValidationException(List.of("body: malformed JSON"));
        }
        if (node == null || !node.isObject()) {
            throw new RequestValidationException(List.of("body: must be a JSON object"));
        }
        return node;
    }

    private static TaskInput parseTaskInput(String body) {
        JsonNode json = readObject(body);
        List<String> problems = new ArrayList<>();

        String title = null;
        JsonNode titleNode = json.get("title");
        if (titleNode == null || titleNode.isNull()) {
            problems.add("title: is required");
        } else if (!titleNode.isTextual()) {
            problems.add("title: must be a string");
        } else {
            title = titleNode.asText();
            if (title.isBlank()) {
                problems.add("title: must not be blank");
            } else if (title.strip().length() > MAX_TITLE) {
                problems.add("title: must be at most " + MAX_TITLE + " characters");
            }
        }

        String description = null;
        JsonNode descriptionNode = json.get("description");
        if (descriptionNode != null && !descriptionNode.isNull()) {
            if (!descriptionNode.isTextual()) {
                problems.add("description: must be a string");
            } else {
                description = descriptionNode.asText();
                if (description.length() > MAX_DESCRIPTION) {
                    problems.add("description: must be at most " + MAX_DESCRIPTION + " characters");
                }
            }
        }

        Priority priority = null;
        JsonNode priorityNode = json.get("priority");
        if (priorityNode != null && !priorityNode.isNull()) {
            priority = parseEnum(priorityNode, Priority.class, "priority", problems);
        }

        LocalDate dueDate = null;
        JsonNode dueNode = json.get("dueDate");
        if (dueNode != null && !dueNode.isNull()) {
            if (!dueNode.isTextual()) {
                problems.add("dueDate: must be a string in yyyy-MM-dd format");
            } else {
                try {
                    dueDate = LocalDate.parse(dueNode.asText());
                } catch (DateTimeParseException e) {
                    problems.add("dueDate: must be a valid date in yyyy-MM-dd format");
                }
            }
        }

        if (!problems.isEmpty()) {
            throw new RequestValidationException(problems);
        }
        return new TaskInput(title, description, priority, dueDate);
    }

    private static <E extends Enum<E>> E parseEnum(JsonNode node, Class<E> type, String field, List<String> problems) {
        if (node.isTextual()) {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(node.asText())) {
                    return constant;
                }
            }
        }
        problems.add(field + ": must be one of " + names(type));
        return null;
    }

    private static String names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", "));
    }

    private static int intParam(HttpRequest request, String name, int defaultValue, int min, int max,
                                List<String> problems) {
        String raw = request.query().get(name);
        if (raw == null) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value >= min && value <= max) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        problems.add(name + ": must be an integer between " + min + " and " + max);
        return defaultValue;
    }

    // ------------------------------------------------------------------ response building

    private static String toJson(Task task) {
        return toNode(task).toString();
    }

    private static ObjectNode toNode(Task task) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", task.getId());
        node.put("title", task.getTitle());
        if (task.getDescription() == null) {
            node.putNull("description");
        } else {
            node.put("description", task.getDescription());
        }
        node.put("status", task.getStatus().name());
        node.put("priority", task.getPriority().name());
        if (task.getDueDate() == null) {
            node.putNull("dueDate");
        } else {
            node.put("dueDate", task.getDueDate().toString());
        }
        node.put("createdAt", task.getCreatedAt().toString());
        return node;
    }

    private static HttpResponse error(int status, String code, String message, List<String> details) {
        return HttpResponse.json(status, errorBody(code, message, details));
    }

    private static String errorBody(String code, String message, List<String> details) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("error", code);
        node.put("message", message);
        if (details != null) {
            ArrayNode array = node.putArray("details");
            details.forEach(array::add);
        }
        return node.toString();
    }
}
