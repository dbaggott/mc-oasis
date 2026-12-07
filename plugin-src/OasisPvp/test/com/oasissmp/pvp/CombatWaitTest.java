package com.oasissmp.pvp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Checks the wait after combat is read back as saved, and a file that can't be used gives the default. */
public final class CombatWaitTest {

    private CombatWaitTest() { }

    public static void main(String[] args) throws IOException {
        List<String> failures = new ArrayList<>();
        Path file = Files.createTempDirectory("combat-wait").resolve("OasisPvp").resolve(CombatWait.FILE_NAME);

        load(failures, file, CombatWait.DEFAULT_SECONDS, List.of());
        for (int seconds : new int[] {0, 90, CombatWait.MAX_SECONDS}) {
            CombatWait.save(file, seconds);
            load(failures, file, seconds, List.of());
        }
        for (String bad : List.of("", "soon", "-1", "3601")) {
            Files.writeString(file, bad);
            load(failures, file, CombatWait.DEFAULT_SECONDS, List.of(bad));
        }

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("combat wait cases right");
    }

    private static void load(List<String> failures, Path file, int expected, List<String> expectedUnusable)
            throws IOException {
        List<String> unusable = new ArrayList<>();
        int seconds = CombatWait.load(file, unusable::add);
        if (seconds != expected || !unusable.equals(expectedUnusable)) {
            failures.add("expected " + expected + " and unusable " + expectedUnusable + ", got " + seconds + " and "
                    + unusable);
        }
    }
}
