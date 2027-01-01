package com.oasissmp.sessions;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which countdown marks are due: at each of {@link #MARKS}, minutes before the
 * end of a session block (negative ones after it), the countdown line is sent,
 * once per block end, if the mark is no earlier than the block's start.
 *
 * <p>A mark is due from its time until {@link #GRACE} after it. One noticed
 * later than that, because the server was down, lagging or hadn't fetched the
 * schedule yet, is skipped rather than sent late.
 *
 * <p>Marks are worked out from the sessions passed at each check, so a block
 * whose end moves counts down to the new end: a mark already sent for the old
 * end is sent again for the new one when its time comes.
 */
final class Countdown {

    static final List<Integer> MARKS = List.of(30, 15, 5, 4, 3, 2, 1, 0, -1, -5, -15, -30);
    private static final Duration GRACE = Duration.ofMinutes(1);
    /** The last mark's distance past the end: a session starting within it continues the block. */
    private static final Duration AFTER_END = Duration.ofMinutes(-MARKS.getLast());

    /** One or more sessions counted down as one, ending when the last ends. */
    record Block(Instant start, Instant end) { }

    /** A mark of a block's countdown, {@code minutes} before the block's end. */
    record Mark(Block block, int minutes) { }

    private record Sent(Instant end, int minutes) { }

    private final Set<Sent> sent = new HashSet<>();

    static String message(int minutes) {
        return "Session end in T minus " + minutes + " minutes";
    }

    /**
     * The sessions' blocks, in order: all-day sessions are dropped, and a
     * session starting no later than {@link #AFTER_END} after a block's end
     * joins that block.
     */
    static List<Block> blocks(List<Session> sessions) {
        List<Block> blocks = new ArrayList<>();
        sessions.stream()
                .filter(session -> !session.allDay())
                .sorted(Comparator.comparing(Session::start))
                .forEach(session -> {
                    Block last = blocks.isEmpty() ? null : blocks.getLast();
                    if (last != null && !session.start().isAfter(last.end().plus(AFTER_END))) {
                        Instant end = session.end().isAfter(last.end()) ? session.end() : last.end();
                        blocks.set(blocks.size() - 1, new Block(last.start(), end));
                    } else {
                        blocks.add(new Block(session.start(), session.end()));
                    }
                });
        return blocks;
    }

    /** The marks due at {@code now}, in order, each of which is then counted as sent. */
    List<Mark> due(Instant now, List<Session> sessions) {
        // A block's marks are all past their grace by then, so what was sent for it is no longer needed.
        sent.removeIf(mark -> mark.end().plus(AFTER_END).plus(GRACE).isBefore(now));
        List<Mark> due = new ArrayList<>();
        for (Block block : blocks(sessions)) {
            for (int minutes : MARKS) {
                Instant at = block.end().minus(Duration.ofMinutes(minutes));
                if (!at.isAfter(now) && at.isAfter(now.minus(GRACE)) && !at.isBefore(block.start())
                        && sent.add(new Sent(block.end(), minutes))) {
                    due.add(new Mark(block, minutes));
                }
            }
        }
        return due;
    }
}
