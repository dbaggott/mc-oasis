package com.oasissmp.freeze;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks who is frozen as players are frozen and unfrozen. */
public final class FreezeTest {

    private FreezeTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        check(failures, !Freeze.NOBODY.includes(player), "nobody is frozen to begin with");
        check(failures, Freeze.EVERYONE.includes(player), "freezing everyone freezes a player");

        Freeze one = Freeze.NOBODY.with(player, true);
        check(failures, one.includes(player), "a player can be frozen alone");
        check(failures, !one.includes(other), "freezing one player leaves another be");
        check(failures, one.with(player, true).equals(one), "freezing them again changes nothing");
        check(failures, one.with(player, false).equals(Freeze.NOBODY), "unfreezing them leaves nobody frozen");

        Freeze allButOne = Freeze.EVERYONE.with(player, false);
        check(failures, !allButOne.includes(player), "a player can be unfrozen while everyone is frozen");
        check(failures, allButOne.includes(other), "unfreezing one player leaves another frozen");
        check(failures, allButOne.with(player, false).equals(allButOne), "unfreezing them again changes nothing");
        check(failures, allButOne.with(player, true).equals(Freeze.EVERYONE), "freezing them leaves everyone frozen");

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("freeze cases right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
