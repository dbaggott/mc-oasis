package com.oasissmp.sessions;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Checks which countdown marks fire, and when, against fixed clocks. */
public final class CountdownTest {

    private static final Instant START = Instant.parse("2026-12-13T21:00:00Z");
    private static final Instant END = Instant.parse("2026-12-13T23:00:00Z");

    private CountdownTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        List<Session> one = List.of(new Session(START, END, false));

        // Every second from an hour before the end to an hour after it.
        Map<Instant, List<Integer>> fired = run(new Countdown(), one, END.minus(Duration.ofHours(1)),
                END.plus(Duration.ofHours(1)));
        Map<Instant, List<Integer>> expected = new TreeMap<>();
        for (int minutes : Countdown.MARKS) {
            expected.put(END.minus(Duration.ofMinutes(minutes)), List.of(minutes));
        }
        check(failures, fired.equals(expected), "each mark fires once, at its time: " + fired);

        check(failures, Countdown.message(30).equals("Session end in T minus 30 minutes"), "the 30 line");
        check(failures, Countdown.message(1).equals("Session end in T minus 1 minutes"), "the 1 line");
        check(failures, Countdown.message(0).equals("Session end in T minus 0 minutes"), "the 0 line");
        check(failures, Countdown.message(-5).equals("Session end in T minus -5 minutes"), "the -5 line");

        // A 20-minute session: 30 comes before it starts.
        List<Session> shortSession = List.of(new Session(END.minus(Duration.ofMinutes(20)), END, false));
        Map<Instant, List<Integer>> shortFired = run(new Countdown(), shortSession,
                END.minus(Duration.ofHours(1)), END.plus(Duration.ofHours(1)));
        check(failures, marks(shortFired).equals(List.of(15, 5, 4, 3, 2, 1, 0, -1, -5, -15, -30)),
                "no mark before the block starts: " + shortFired);
        Map<Instant, List<Integer>> atStart = run(new Countdown(),
                List.of(new Session(END.minus(Duration.ofMinutes(15)), END, false)),
                END.minus(Duration.ofHours(1)), END.minus(Duration.ofMinutes(14)));
        check(failures, marks(atStart).equals(List.of(15)), "a mark at the block's start fires: " + atStart);

        // The first check comes after T minus 15, by a little over or under a minute.
        Instant fifteen = END.minus(Duration.ofMinutes(15));
        check(failures, new Countdown().due(fifteen.plusSeconds(61), one).isEmpty(),
                "a mark over a minute past at the first check is skipped");
        Countdown justLate = new Countdown();
        check(failures, minutes(justLate.due(fifteen.plusSeconds(59), one)).equals(List.of(15)),
                "a mark under a minute past at the first check fires");
        check(failures, justLate.due(fifteen.plusSeconds(59), one).isEmpty(), "and only once");

        // Two sessions 20 minutes apart are one block, ending at the second's end.
        Instant secondStart = END.plus(Duration.ofMinutes(20));
        Instant secondEnd = secondStart.plus(Duration.ofHours(2));
        List<Session> close = List.of(new Session(secondStart, secondEnd, false), new Session(START, END, false));
        check(failures, Countdown.blocks(close).equals(List.of(new Countdown.Block(START, secondEnd))),
                "sessions 20 minutes apart merge: " + Countdown.blocks(close));
        Map<Instant, List<Integer>> merged = run(new Countdown(), close, START, secondEnd.plus(Duration.ofHours(1)));
        check(failures, marks(merged).equals(Countdown.MARKS)
                        && merged.keySet().iterator().next().equals(secondEnd.minus(Duration.ofMinutes(30))),
                "the merged block counts down to the later end: " + merged);

        Instant farStart = END.plus(Duration.ofMinutes(40));
        Instant farEnd = farStart.plus(Duration.ofHours(2));
        List<Session> apart = List.of(new Session(START, END, false), new Session(farStart, farEnd, false));
        check(failures, Countdown.blocks(apart).equals(
                        List.of(new Countdown.Block(START, END), new Countdown.Block(farStart, farEnd))),
                "sessions 40 minutes apart don't merge: " + Countdown.blocks(apart));
        Map<Instant, List<Integer>> both = run(new Countdown(), apart, START, farEnd.plus(Duration.ofHours(1)));
        List<Integer> twice = new ArrayList<>(Countdown.MARKS);
        twice.addAll(Countdown.MARKS);
        check(failures, marks(both).equals(twice), "each of two blocks counts down: " + both);

        // All-day sessions: no blocks, no marks.
        Instant day = Instant.parse("2026-12-13T08:00:00Z");
        List<Session> allDay = List.of(new Session(day, day.plus(Duration.ofDays(1)), true));
        check(failures, Countdown.blocks(allDay).isEmpty(), "an all-day session makes no block");
        check(failures, run(new Countdown(), allDay, day, day.plus(Duration.ofDays(1)).plus(Duration.ofHours(1)))
                .isEmpty(), "an all-day session makes no marks");

        // The end moves 10 minutes later at T minus 10 (after 30 and 15 have fired).
        Countdown moving = new Countdown();
        Instant movedAt = END.minus(Duration.ofMinutes(10));
        Map<Instant, List<Integer>> before = run(moving, one, END.minus(Duration.ofHours(1)), movedAt);
        Instant newEnd = END.plus(Duration.ofMinutes(10));
        List<Session> moved = List.of(new Session(START, newEnd, false));
        Map<Instant, List<Integer>> after = run(moving, moved, movedAt, newEnd.plus(Duration.ofHours(1)));
        check(failures, marks(before).equals(List.of(30, 15)), "before the move, 30 and 15: " + before);
        // 15 is due again at the new end's T minus 15, 5 minutes after the move.
        check(failures, marks(after).equals(List.of(15, 5, 4, 3, 2, 1, 0, -1, -5, -15, -30))
                        && after.containsKey(newEnd.minus(Duration.ofMinutes(15))),
                "after the move, the marks still ahead count down to the new end: " + after);
        // Moved back to the first end: its marks still ahead fire, none twice.
        Countdown back = new Countdown();
        run(back, one, END.minus(Duration.ofHours(1)), movedAt);
        run(back, moved, movedAt, movedAt.plusSeconds(30));
        Map<Instant, List<Integer>> returned = run(back, one, movedAt.plusSeconds(30), END.plus(Duration.ofHours(1)));
        check(failures, marks(returned).equals(List.of(5, 4, 3, 2, 1, 0, -1, -5, -15, -30)),
                "no mark fires twice for the same end: " + returned);
        // The clock stepping back over a mark already sent doesn't send it again.
        Countdown stepped = new Countdown();
        run(stepped, one, END.minus(Duration.ofMinutes(2)), END.plusSeconds(1));
        check(failures, stepped.due(END.minusSeconds(1), one).isEmpty() && stepped.due(END, one).isEmpty(),
                "the clock stepping back sends no mark again for the same end");

        // An empty schedule.
        check(failures, run(new Countdown(), List.of(), START, END.plus(Duration.ofHours(1))).isEmpty(),
                "an empty schedule makes no marks");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("countdown cases right");
    }

    /** What fires checking once a second from {@code from} up to {@code until}, by the time it fired. */
    private static Map<Instant, List<Integer>> run(Countdown countdown, List<Session> sessions, Instant from,
            Instant until) {
        Map<Instant, List<Integer>> fired = new TreeMap<>();
        for (Instant now = from; now.isBefore(until); now = now.plusSeconds(1)) {
            List<Integer> due = minutes(countdown.due(now, sessions));
            if (!due.isEmpty()) {
                fired.put(now, due);
            }
        }
        return fired;
    }

    private static List<Integer> minutes(List<Countdown.Mark> due) {
        return due.stream().map(Countdown.Mark::minutes).toList();
    }

    private static List<Integer> marks(Map<Instant, List<Integer>> fired) {
        return fired.values().stream().flatMap(List::stream).toList();
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
