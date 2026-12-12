package com.oasissmp.sessions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Checks reading the sessions from an /api/schedule response. */
public final class SessionTest {

    private SessionTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        List<Session> sessions = Session.parseAll("""
                {"timeZone":"America/Los_Angeles","sessions":[
                  {"start":"2026-12-13T21:00:00.000Z","end":"2026-12-13T23:00:00.000Z","allDay":false,
                   "title":"OASIS SMP Session","description":null},
                  {"start":"2026-12-14T08:00:00.000Z","end":"2026-12-15T08:00:00.000Z","allDay":true,
                   "title":"Holiday","description":"<b>no session</b>"}]}
                """);
        check(failures, sessions.equals(List.of(
                new Session(Instant.parse("2026-12-13T21:00:00Z"), Instant.parse("2026-12-13T23:00:00Z"), false),
                new Session(Instant.parse("2026-12-14T08:00:00Z"), Instant.parse("2026-12-15T08:00:00Z"), true))),
                "reads each session's start, end and allDay: " + sessions);
        check(failures, Session.parseAll("{\"timeZone\":\"UTC\",\"sessions\":[]}").isEmpty(),
                "reads an empty schedule");

        for (String malformed : List.of(
                "",
                "not json",
                "[]",
                "{\"error\":\"schedule unavailable\"}",
                "{\"sessions\":{}}",
                "{\"sessions\":[1]}",
                "{\"sessions\":[{\"start\":\"2026-12-13T21:00:00Z\",\"allDay\":false}]}",
                "{\"sessions\":[{\"start\":\"yesterday\",\"end\":\"2026-12-13T23:00:00Z\",\"allDay\":false}]}",
                "{\"sessions\":[{\"start\":\"2026-12-13T21:00:00Z\",\"end\":\"2026-12-13T23:00:00Z\","
                        + "\"allDay\":\"no\"}]}")) {
            try {
                Session.parseAll(malformed);
                failures.add("refuses " + malformed);
            } catch (IllegalArgumentException expected) {
                // refused, as it should be
            }
        }

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("schedule reading cases right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
