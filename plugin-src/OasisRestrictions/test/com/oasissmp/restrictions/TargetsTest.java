package com.oasissmp.restrictions;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks who a restriction is on as players are added and taken off. */
public final class TargetsTest {

    private TargetsTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        check(failures, !Targets.NOBODY.includes(player), "nobody is included to begin with");
        check(failures, Targets.EVERYONE.includes(player), "including everyone includes a player");

        Targets one = Targets.NOBODY.with(player, true);
        check(failures, one.includes(player), "a player can be included alone");
        check(failures, !one.includes(other), "including one player leaves another be");
        check(failures, one.with(player, true).equals(one), "including them again changes nothing");
        check(failures, one.with(player, false).equals(Targets.NOBODY), "taking them off leaves nobody included");

        Targets allButOne = Targets.EVERYONE.with(player, false);
        check(failures, !allButOne.includes(player), "a player can be taken off while everyone is included");
        check(failures, allButOne.includes(other), "taking one player off leaves another included");
        check(failures, allButOne.with(player, false).equals(allButOne), "taking them off again changes nothing");
        check(failures, allButOne.with(player, true).equals(Targets.EVERYONE), "including them leaves everyone included");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("target cases right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
