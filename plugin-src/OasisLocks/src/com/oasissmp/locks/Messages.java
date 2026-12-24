package com.oasissmp.locks;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Everything players are told in chat. {@code noun} is what they call the
 * block: "chest", "barrel" or "shulker box".
 */
final class Messages {

    static final String DESCRIPTION = "Shows the owner and settings of the chest you're looking at";

    private Messages() { }

    static Component locked(String noun, String owner) {
        return bad("This " + noun + " is locked. It belongs to " + owner + ".");
    }

    static Component cantBreak(String noun, String owner) {
        return bad("You can't break this " + noun + ". It belongs to " + owner + ".");
    }

    static Component lookAtOne() {
        return bad("Look at a chest, barrel or shulker box, then try again.");
    }

    static Component unowned(String noun) {
        return note("This " + noun + " has no owner.");
    }

    static Component summary(String owner, List<String> allowed, Lock lock) {
        return note("Owner: " + owner
                + "\nLocked: " + onOff(lock.locked())
                // The rest applies only while it's locked.
                + (lock.locked() ? "\nAllowed players: " + (allowed.isEmpty() ? "none" : String.join(", ", allowed))
                        + "\nHoppers: " + onOff(lock.hoppers())
                        + "\nCopper golems: " + onOff(lock.golems()) : ""));
    }

    static Component playersOnly() {
        return bad("Only a player can use /chest.");
    }

    static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    private static Component note(String text) {
        return Component.text(text, NamedTextColor.YELLOW);
    }

    private static Component bad(String text) {
        return Component.text(text, NamedTextColor.RED);
    }
}
