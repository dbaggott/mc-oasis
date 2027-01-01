package com.oasissmp.sessions;

import com.oasissmp.sessions.Countdown.Block;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * When the server shuts down after a session block: {@link #DELAY} past its
 * end, and no sooner than {@link #NOTICE} after players are first warned.
 *
 * <p>Worked out from the sessions passed at each check, so the shutdown follows
 * an end that moves. A block is left alone once {@link Countdown#AFTER_END} has
 * passed since its end, or if the server started after its shutdown was due:
 * the server is then up for something else.
 *
 * <p>Turning it off is for one block, and isn't saved, so a restart turns it
 * back on.
 */
final class AutoShutdown {

    static final Duration DELAY = Duration.ofMinutes(5);
    static final Duration NOTICE = Duration.ofMinutes(1);

    /** What to do at a check. */
    sealed interface Step { }

    /** Warn players that the server shuts down in this many minutes. */
    record Warn(long minutes) implements Step { }

    /** Tell players, who were warned, that the server isn't shutting down after all. */
    record Cancel() implements Step { }

    record ShutDown() implements Step { }

    private final Instant serverStart;
    private Block offFor;
    // When players were first warned of the shutdown now coming, and the minutes
    // they were last told; null while none is.
    private Instant warnedAt;
    private Warn lastWarning;

    AutoShutdown(Instant serverStart) {
        this.serverStart = serverStart;
    }

    /** The block the server shuts down after next: under way, just ended or still to come. */
    Optional<Block> next(Instant now, List<Session> sessions) {
        return Countdown.blocks(sessions).stream()
                .filter(block -> block.end().plus(Countdown.AFTER_END).isAfter(now))
                .filter(block -> block.end().plus(DELAY).isAfter(serverStart))
                .findFirst();
    }

    /** When the server shuts down after {@code block}, as things stand at {@code now}. */
    Instant at(Block block, Instant now) {
        Instant scheduled = block.end().plus(DELAY);
        Instant noticed = (warnedAt == null ? now : warnedAt).plus(NOTICE);
        return noticed.isAfter(scheduled) ? noticed : scheduled;
    }

    /** What's due at {@code now}, if anything; {@code held} while the server is to be left up. */
    Optional<Step> check(Instant now, List<Session> sessions, boolean held) {
        Optional<Block> ended = next(now, sessions)
                .filter(block -> !held && isOn(block) && !block.end().isAfter(now));
        if (ended.isEmpty()) {
            boolean warned = warnedAt != null;
            warnedAt = null;
            lastWarning = null;
            return warned ? Optional.of(new Cancel()) : Optional.empty();
        }
        if (warnedAt == null) {
            warnedAt = now;
        }
        Duration left = Duration.between(now, at(ended.get(), now));
        if (!left.isPositive()) {
            return Optional.of(new ShutDown());
        }
        // Rounded up, so it never says 0 minutes.
        Warn warning = new Warn(left.plusMinutes(1).minusNanos(1).toMinutes());
        if (warning.equals(lastWarning)) {
            return Optional.empty();
        }
        lastWarning = warning;
        return Optional.of(warning);
    }

    /** By overlap, so a block turned off stays so when its start or end moves. */
    boolean isOn(Block block) {
        return offFor == null || !block.start().isBefore(offFor.end()) || !offFor.start().isBefore(block.end());
    }

    void turnOff(Block block) {
        offFor = block;
    }

    void turnOn() {
        offFor = null;
    }
}
