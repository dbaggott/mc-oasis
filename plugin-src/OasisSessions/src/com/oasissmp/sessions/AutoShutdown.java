package com.oasissmp.sessions;

import com.oasissmp.sessions.Countdown.Block;
import com.oasissmp.sessions.Countdown.Mark;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Which session blocks the server shuts down after: every one, {@link #DELAY}
 * past its end, except the one it was last turned off for.
 *
 * <p>Being off belongs to a block by its start, so it holds when the block's
 * end moves and no longer applies to the next block. It isn't saved, so a
 * restart turns it back on.
 */
final class AutoShutdown {

    /** One of {@link Countdown#MARKS}, so the shutdown comes due as that mark does. */
    static final Duration DELAY = Duration.ofMinutes(5);

    private Instant offForStart;

    /** The block the server would shut down after next: under way, just ended or still to come. */
    static Optional<Block> next(Instant now, List<Session> sessions) {
        return Countdown.blocks(sessions).stream().filter(block -> at(block).isAfter(now)).findFirst();
    }

    static Instant at(Block block) {
        return block.end().plus(DELAY);
    }

    /** How long after {@code mark} its block's shutdown comes: zero at the shutdown, negative past it. */
    static Duration after(Mark mark) {
        return DELAY.plusMinutes(mark.minutes());
    }

    boolean isOn(Block block) {
        return !block.start().equals(offForStart);
    }

    void turnOff(Block block) {
        offForStart = block.start();
    }

    void turnOn(Block block) {
        if (!isOn(block)) {
            offForStart = null;
        }
    }
}
