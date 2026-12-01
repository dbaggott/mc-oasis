package com.oasissmp.gamemodeswitcher;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks which op-level statuses a switcher's client gets raised: levels 0 and
 * 1 to 2, and 2 to 4 left as they are, so an op never loses a level.
 */
public final class SwitcherStatusTest {

    private SwitcherStatusTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        int[][] cases = {{24, 26}, {25, 26}, {26, 26}, {27, 27}, {28, 28}};
        for (int[] c : cases) {
            int actual = OasisGameModeSwitcher.switcherStatus(c[0]);
            if (actual != c[1]) {
                failures.add("status " + c[0] + " became " + actual + ", expected " + c[1]);
            }
        }
        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("SwitcherStatusTest: passed");
    }
}
