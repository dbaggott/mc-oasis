package com.oasissmp.restrictions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks when a player speaking into a silenced voice chat is reminded. */
public final class RemindersTest {

    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    private RemindersTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        Reminders reminders = new Reminders();
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        check(failures, reminders.due(player, NOW), "a player is reminded the first time");
        check(failures, !reminders.due(player, NOW.plusMillis(20)), "not again on their next packet");
        check(failures, reminders.due(other, NOW.plusMillis(20)), "another player is reminded apart");
        check(failures, !reminders.due(player, NOW.plus(Reminders.INTERVAL).minusMillis(1)),
                "not again within the interval");
        check(failures, reminders.due(player, NOW.plus(Reminders.INTERVAL)), "again once the interval's up");

        reminders.forget(player);
        check(failures, reminders.due(player, NOW.plus(Reminders.INTERVAL).plusMillis(1)),
                "a forgotten player is reminded straight away");

        reminders.clear();
        check(failures, reminders.due(player, NOW.plus(Reminders.INTERVAL).plusMillis(2)),
                "after clearing, a player is reminded straight away");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("reminder cases right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
