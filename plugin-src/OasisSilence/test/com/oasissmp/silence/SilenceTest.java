package com.oasissmp.silence;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks who is silenced as players are silenced and unsilenced. */
public final class SilenceTest {

    private SilenceTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        check(failures, !Silence.NOBODY.includes(player), "nobody is silenced to begin with");
        check(failures, Silence.EVERYONE.includes(player), "silencing everyone silences a player");

        Silence one = Silence.NOBODY.with(player, true);
        check(failures, one.includes(player), "a player can be silenced alone");
        check(failures, !one.includes(other), "silencing one player leaves another be");
        check(failures, one.with(player, true).equals(one), "silencing them again changes nothing");
        check(failures, one.with(player, false).equals(Silence.NOBODY), "unsilencing them leaves nobody silenced");

        Silence allButOne = Silence.EVERYONE.with(player, false);
        check(failures, !allButOne.includes(player), "a player can be unsilenced while everyone is silenced");
        check(failures, allButOne.includes(other), "unsilencing one player leaves another silenced");
        check(failures, allButOne.with(player, false).equals(allButOne), "unsilencing them again changes nothing");
        check(failures, allButOne.with(player, true).equals(Silence.EVERYONE), "silencing them leaves everyone silenced");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("silence cases right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
