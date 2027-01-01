package com.oasissmp.sessions;

import com.oasissmp.sessions.AutoShutdown.Cancel;
import com.oasissmp.sessions.AutoShutdown.ShutDown;
import com.oasissmp.sessions.AutoShutdown.Step;
import com.oasissmp.sessions.AutoShutdown.Warn;
import com.oasissmp.sessions.Countdown.Block;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Checks when the server warns and shuts down after a session, against fixed clocks. */
public final class AutoShutdownTest {

    private static final Instant START = Instant.parse("2026-12-13T21:00:00Z");
    private static final Instant END = Instant.parse("2026-12-13T23:00:00Z");
    private static final Block BLOCK = new Block(START, END);
    private static final List<Session> ONE = List.of(new Session(START, END, false));

    private AutoShutdownTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        Map<Instant, Step> plain = run(new AutoShutdown(START), ONE, false, START, at(5, 1));
        check(failures, plain.equals(Map.of(at(0, 0), new Warn(5), at(1, 0), new Warn(4), at(2, 0), new Warn(3),
                at(3, 0), new Warn(2), at(4, 0), new Warn(1), at(5, 0), new ShutDown())),
                "warns each minute from the end, then shuts down 5 minutes after it: " + plain);

        // The calendar ends the session early, and that's fetched after its shutdown was due.
        AutoShutdown early = new AutoShutdown(START);
        List<Session> longer = List.of(new Session(START, END.plus(Duration.ofHours(1)), false));
        check(failures, run(early, longer, false, START, at(6, 30)).isEmpty(), "nothing while under way");
        Map<Instant, Step> late = run(early, ONE, false, at(6, 30), at(7, 31));
        check(failures, late.equals(Map.of(at(6, 30), new Warn(1), at(7, 30), new ShutDown())),
                "an end fetched late still gets a minute's warning: " + late);

        // Turned off, then back on 10 seconds before the shutdown was due.
        AutoShutdown toggled = new AutoShutdown(START);
        toggled.turnOff(BLOCK);
        check(failures, run(toggled, ONE, false, START, at(4, 50)).isEmpty(), "nothing while off");
        toggled.turnOn();
        Map<Instant, Step> back = run(toggled, ONE, false, at(4, 50), at(5, 51));
        check(failures, back.equals(Map.of(at(4, 50), new Warn(1), at(5, 50), new ShutDown())),
                "turned back on late, it gives a minute's warning: " + back);

        // Called off after the first warning: turned off, held, or the session extended.
        for (String how : List.of("off", "held", "extended")) {
            AutoShutdown stopped = new AutoShutdown(START);
            run(stopped, ONE, false, START, at(0, 30));
            if (how.equals("off")) {
                stopped.turnOff(BLOCK);
            }
            Map<Instant, Step> after = run(stopped, how.equals("extended") ? longer : ONE, how.equals("held"),
                    at(0, 30), at(40, 0));
            check(failures, after.equals(Map.of(at(0, 30), new Cancel())), how + " calls it off, once: " + after);
        }

        // Held past the end and let go long after: the server is up for something else.
        AutoShutdown held = new AutoShutdown(START);
        run(held, ONE, true, START, at(31, 0));
        check(failures, run(held, ONE, false, at(31, 0), at(60, 0)).isEmpty(), "nothing long after the end");
        check(failures, run(new AutoShutdown(at(6, 0)), ONE, false, at(6, 0), at(60, 0)).isEmpty(),
                "nothing when the server started after the shutdown was due");

        Session second = new Session(START.plus(Duration.ofDays(7)), END.plus(Duration.ofDays(7)), false);
        Block secondBlock = new Block(second.start(), second.end());
        List<Session> both = List.of(ONE.getFirst(), second);
        AutoShutdown off = new AutoShutdown(START);
        check(failures, off.next(START, both).equals(Optional.of(BLOCK)), "the session under way is next");
        check(failures, off.next(at(29, 0), both).equals(Optional.of(BLOCK)), "and for a while after it ends");
        check(failures, off.next(at(30, 0), both).equals(Optional.of(secondBlock)), "then the one after is");
        check(failures, off.next(START, List.of()).isEmpty(), "an empty schedule has none");
        off.turnOff(BLOCK);
        check(failures, !off.isOn(new Block(START.minus(Duration.ofHours(1)), END.plus(Duration.ofHours(1)))),
                "still off when the session's start and end move");
        check(failures, off.isOn(secondBlock), "on for the next session");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("auto-shutdown cases right");
    }

    private static Instant at(int minutesPastEnd, int seconds) {
        return END.plusSeconds(minutesPastEnd * 60L + seconds);
    }

    /** What comes of checking once a second from {@code from} up to {@code until}, by when it did. */
    private static Map<Instant, Step> run(AutoShutdown autoShutdown, List<Session> sessions, boolean held,
            Instant from, Instant until) {
        Map<Instant, Step> steps = new TreeMap<>();
        for (Instant now = from; now.isBefore(until); now = now.plusSeconds(1)) {
            Instant at = now;
            autoShutdown.check(now, sessions, held).ifPresent(step -> steps.put(at, step));
        }
        return steps;
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
