package com.example.taskapi.web;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** A minimal, framework-independent HTTP request. */
public record HttpRequest(String method, String path, Map<String, String> query, String body) {

    /** Splits a request target such as {@code /api/tasks?status=DONE&page=1} into path and query parameters. */
    public static HttpRequest of(String method, String target, String body) {
        String path = target;
        Map<String, String> query = new LinkedHashMap<>();
        int questionMark = target.indexOf('?');
        if (questionMark >= 0) {
            path = target.substring(0, questionMark);
            for (String pair : target.substring(questionMark + 1).split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String key = eq >= 0 ? pair.substring(0, eq) : pair;
                String value = eq >= 0 ? pair.substring(eq + 1) : "";
                query.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
            }
        }
        return new HttpRequest(method.toUpperCase(Locale.ROOT), path, query, body);
    }
}
