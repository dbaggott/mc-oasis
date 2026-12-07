package com.oasissmp.pvp;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks who can hurt whom, and when a player can turn PvP off. */
public final class PvpStateTest {

    private static final Duration WAIT = Duration.ofSeconds(60);
    private static final Instant START = Instant.EPOCH;

    private PvpStateTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        PvpState state = new PvpState();
        check(failures, !state.hasJoined(a), "a player hasn't joined to begin with");
        state.join(a, START);
        state.join(b, START);
        check(failures, state.hasJoined(a), "a player who joined has joined");
        check(failures, !state.isOn(a), "PvP is off to begin with");
        check(failures, !state.canHurt(a, b), "two players with PvP off can't hurt each other");
        check(failures, state.canHurt(a, a), "a player with PvP off can hurt themselves");
        state.turnOn(a);
        check(failures, !state.canHurt(a, b), "a player with PvP on can't hurt one with it off");
        check(failures, !state.canHurt(b, a), "a player with PvP off can't hurt one with it on");
        state.turnOn(b);
        check(failures, state.canHurt(a, b) && state.canHurt(b, a), "two players with PvP on can hurt each other");
        state.hurt(a, a, at(0));
        left(failures, state, a, 0, 0, "hurting yourself isn't combat");
        check(failures, !state.isOn(a), "PvP turns off out of combat");

        state = fight(a, b);
        left(failures, state, a, 10, 50, "the attacker has to wait");
        left(failures, state, b, 10, 50, "so does the victim");
        check(failures, state.isOn(a), "a refused /pvp off leaves PvP on");
        state.hurt(b, a, at(30));
        left(failures, state, a, 40, 50, "another hit starts the wait again");
        left(failures, state, a, 89, 1, "the wait lasts to its end");
        left(failures, state, a, 90, 0, "and no longer");

        state = fight(a, b);
        check(failures, state.turnOff(a, Duration.ofSeconds(90), at(10)).equals(Duration.ofSeconds(80)),
                "a longer wait applies to a player already waiting");
        check(failures, state.turnOff(a, Duration.ofSeconds(5), at(10)).isZero(), "so does a shorter one");

        state = fight(a, b);
        state.leave(a, at(10));
        check(failures, state.hasJoined(a), "a player who left has still joined");
        check(failures, state.isOn(a), "leaving keeps PvP on");
        state.join(a, at(1000));
        left(failures, state, a, 1000, 50, "the wait doesn't run while the player is away");
        state.leave(a, at(1020));
        state.join(a, at(2000));
        left(failures, state, a, 2000, 30, "however often they leave");
        left(failures, state, a, 2030, 0, "and it runs out once they're back");

        state = fight(a, b);
        state.leave(a, at(50));
        state.hurt(a, b, at(500));
        state.join(a, at(1000));
        left(failures, state, a, 1000, 60, "a pet's bite while its owner is away starts their wait again");

        state = fight(a, b);
        state.endCombat(b);
        left(failures, state, b, 1, 0, "a player whose combat ended can turn PvP off");
        left(failures, state, a, 1, 59, "the other still has to wait");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("PvP state cases right");
    }

    /** Both online with PvP on, and one hit by the other at the start. */
    private static PvpState fight(UUID attacker, UUID victim) {
        PvpState state = new PvpState();
        for (UUID player : List.of(attacker, victim)) {
            state.join(player, START);
            state.turnOn(player);
        }
        state.hurt(attacker, victim, START);
        return state;
    }

    private static Instant at(long seconds) {
        return START.plusSeconds(seconds);
    }

    private static void left(List<String> failures, PvpState state, UUID player, long at, long expected,
            String expectation) {
        Duration left = state.turnOff(player, WAIT, at(at));
        check(failures, left.equals(Duration.ofSeconds(expected)), expectation + ": " + left + " left");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
