package com.oasissmp.sessions;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A session on the schedule, as the website's {@code /api/schedule} lists it. */
record Session(Instant start, Instant end, boolean allDay) {

    /**
     * The sessions in an {@code /api/schedule} response:
     * {@code { "sessions": [{ "start", "end", "allDay", ... }] }}, with start and end ISO 8601 instants.
     *
     * @throws IllegalArgumentException if {@code json} isn't that shape
     */
    static List<Session> parseAll(String json) {
        try {
            JsonElement sessions = object(JsonParser.parseString(json)).get("sessions");
            if (sessions == null || !sessions.isJsonArray()) {
                throw new IllegalArgumentException("no sessions array");
            }
            List<Session> parsed = new ArrayList<>();
            for (JsonElement element : sessions.getAsJsonArray()) {
                JsonObject session = object(element);
                parsed.add(new Session(
                        Instant.parse(field(session, "start").getAsString()),
                        Instant.parse(field(session, "end").getAsString()),
                        bool(field(session, "allDay"))));
            }
            return List.copyOf(parsed);
        } catch (JsonParseException | DateTimeException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    private static JsonObject object(JsonElement element) {
        if (!element.isJsonObject()) {
            throw new IllegalArgumentException("expected an object, got " + element);
        }
        return element.getAsJsonObject();
    }

    private static JsonElement field(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive()) {
            throw new IllegalArgumentException("a session without " + name + ": " + object);
        }
        return value;
    }

    private static boolean bool(JsonElement value) {
        if (!value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("allDay isn't true or false: " + value);
        }
        return value.getAsBoolean();
    }
}
