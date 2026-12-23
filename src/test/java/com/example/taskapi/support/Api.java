package com.example.taskapi.support;

import com.example.taskapi.web.HttpRequest;
import com.example.taskapi.web.HttpResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Helpers for building requests and reading JSON responses in tests. */
public final class Api {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Api() {
    }

    public static HttpRequest get(String target) {
        return HttpRequest.of("GET", target, null);
    }

    public static HttpRequest delete(String target) {
        return HttpRequest.of("DELETE", target, null);
    }

    public static HttpRequest post(String target, String body) {
        return HttpRequest.of("POST", target, body);
    }

    public static HttpRequest put(String target, String body) {
        return HttpRequest.of("PUT", target, body);
    }

    public static HttpRequest patch(String target, String body) {
        return HttpRequest.of("PATCH", target, body);
    }

    /** Builds a JSON object from alternating keys and values (String, Number or null). */
    public static String body(Object... keysAndValues) {
        ObjectNode node = MAPPER.createObjectNode();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            String key = (String) keysAndValues[i];
            Object value = keysAndValues[i + 1];
            if (value == null) {
                node.putNull(key);
            } else if (value instanceof Number number) {
                node.put(key, number.longValue());
            } else {
                node.put(key, value.toString());
            }
        }
        return node.toString();
    }

    public static JsonNode json(HttpResponse response) {
        return json(response.body());
    }

    public static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new AssertionError("Not valid JSON: " + text, e);
        }
    }
}
