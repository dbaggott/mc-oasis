package com.oasissmp.pvp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Consumer;

/**
 * How many seconds after combat a player has to wait to turn PvP off, saved in
 * {@value #FILE_NAME} on the world volume, which the image never carries, so
 * it outlasts restarts and new images.
 */
final class CombatWait {

    static final String FILE_NAME = "combat-wait-seconds.txt";
    static final int DEFAULT_SECONDS = 60;
    static final int MAX_SECONDS = 3600;

    private CombatWait() { }

    /** The wait saved in {@code file}, or the default if there is none; one it can't use is handed to {@code unusable}. */
    static int load(Path file, Consumer<String> unusable) throws IOException {
        if (!Files.exists(file)) {
            return DEFAULT_SECONDS;
        }
        String saved = Files.readString(file).strip();
        try {
            int seconds = Integer.parseInt(saved);
            if (seconds >= 0 && seconds <= MAX_SECONDS) {
                return seconds;
            }
        } catch (NumberFormatException e) {
            // Reported below, with a number out of bounds.
        }
        unusable.accept(saved);
        return DEFAULT_SECONDS;
    }

    // Written beside the file and moved over it, so a crash mid-write leaves the old one.
    static void save(Path file, int seconds) throws IOException {
        Files.createDirectories(file.getParent());
        Path written = file.resolveSibling(file.getFileName() + ".new");
        Files.write(written, List.of(Integer.toString(seconds)));
        Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
