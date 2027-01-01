package com.oasissmp.sessions;

import com.oasissmp.sessions.Countdown.Block;
import com.oasissmp.sessions.Countdown.Mark;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Checks when the server shuts down after a session, and which session turning that off is for. */
public final class AutoShutdownTest {

    private static final Instant START = Instant.parse("2026-12-13T21:00:00Z");
    private static final Instant END = Instant.parse("2026-12-13T23:00:00Z");

    private AutoShutdownTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        Session session = new Session(START, END, false);
        Session later = new Session(START.plus(Duration.ofDays(7)), END.plus(Duration.ofDays(7)), false);
        Block block = new Block(START, END);
        Block laterBlock = new Block(later.start(), later.end());

        // The countdown has one mark at the shutdown, 5 minutes after the end.
        Countdown countdown = new Countdown();
        List<Instant> shutdowns = new ArrayList<>();
        for (Instant now = START; now.isBefore(END.plus(Duration.ofHours(1))); now = now.plusSeconds(1)) {
            for (Mark mark : countdown.due(now, List.of(session))) {
                if (AutoShutdown.after(mark).isZero()) {
                    shutdowns.add(now);
                }
            }
        }
        check(failures, shutdowns.equals(List.of(END.plus(Duration.ofMinutes(5)))),
                "shuts down once, 5 minutes after the end: " + shutdowns);
        check(failures, AutoShutdown.after(new Mark(block, 0)).equals(Duration.ofMinutes(5)),
                "5 minutes are left at the end");

        List<Session> both = List.of(session, later);
        check(failures, AutoShutdown.next(START.minusSeconds(60), both).equals(Optional.of(block)),
                "before a session, it's next");
        check(failures, AutoShutdown.next(END.plusSeconds(299), both).equals(Optional.of(block)),
                "a session is next until its shutdown");
        check(failures, AutoShutdown.next(END.plusSeconds(300), both).equals(Optional.of(laterBlock)),
                "from its shutdown on, the one after is");
        check(failures, AutoShutdown.next(START, List.of()).isEmpty(), "an empty schedule has none");

        AutoShutdown autoShutdown = new AutoShutdown();
        check(failures, autoShutdown.isOn(block), "on by default");
        autoShutdown.turnOff(block);
        check(failures, !autoShutdown.isOn(block), "turned off");
        check(failures, !autoShutdown.isOn(new Block(START, END.plus(Duration.ofMinutes(30)))),
                "still off when the session's end moves");
        check(failures, autoShutdown.isOn(laterBlock), "on for the next session");
        autoShutdown.turnOn(laterBlock);
        check(failures, !autoShutdown.isOn(block), "turning it on for another session leaves this one off");
        autoShutdown.turnOn(block);
        check(failures, autoShutdown.isOn(block), "turned back on");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("auto-shutdown cases right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
