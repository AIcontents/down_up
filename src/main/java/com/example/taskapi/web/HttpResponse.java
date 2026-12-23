package com.example.taskapi.web;

import java.util.LinkedHashMap;
import java.util.Map;

/** A minimal, framework-independent HTTP response. */
public record HttpResponse(int status, Map<String, String> headers, String body) {

    public static final String JSON = "application/json; charset=utf-8";

    public static HttpResponse json(int status, String body) {
        return new HttpResponse(status, Map.of("Content-Type", JSON), body);
    }

    public static HttpResponse created(String location, String body) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", JSON);
        headers.put("Location", location);
        return new HttpResponse(201, headers, body);
    }

    public static HttpResponse noContent() {
        return new HttpResponse(204, Map.of(), "");
    }

    /** Case-insensitive header lookup; {@code null} if the header is absent. */
    public String header(String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
