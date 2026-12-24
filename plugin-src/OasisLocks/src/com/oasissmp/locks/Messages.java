package com.oasissmp.locks;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Everything players are told. {@code noun} is what they call the block:
 * "chest", "barrel" or "shulker box".
 */
final class Messages {

    static final String DESCRIPTION = "Shows who can use the chest you're looking at, and locks or shares it";

    private Messages() { }

    // Shown above the hotbar.

    static Component placed(String noun) {
        return good("Your " + noun + " is locked. Use /chest allow <player> to share it.");
    }

    static Component locked(String noun, String owner) {
        return bad("This " + noun + " is locked. It belongs to " + owner + ".");
    }

    static Component cantBreak(String noun, String owner) {
        return bad("You can't break this " + noun + ". It's locked and belongs to " + owner + ".");
    }

    // Shown in chat.

    static Component joined(String owner, boolean canOpen) {
        return note("You added to " + owner + "'s chest, so the whole chest belongs to " + owner + "."
                + (canOpen ? "" : " It's locked, so you can't open it."));
    }

    static Component joinedUnowned() {
        return note("You added to a chest with no owner, so the whole chest isn't locked. Anyone can use it.");
    }

    static Component lookAtOne() {
        return bad("Look at a chest, barrel or shulker box, then try again.");
    }

    static Component unowned(String noun) {
        return note("This " + noun + " has no owner, so anyone can use it. If it's yours, break it and place it again"
                + " to lock it.");
    }

    static Component notYours(String noun, String owner) {
        return bad("Only " + owner + " can change this " + noun + ".");
    }

    static Component summary(String noun, String owner, boolean locked) {
        return note("This " + noun + " belongs to " + owner + ". It's " + (locked ? "locked" : "unlocked") + ".");
    }

    static Component allowedPlayers(List<String> names) {
        return note("Allowed players: " + (names.isEmpty() ? "none" : String.join(", ", names)));
    }

    static Component movers(boolean hoppers, boolean golems) {
        return note("Hoppers: " + onOff(hoppers) + ". Copper golems: " + onOff(golems) + ".");
    }

    static Component whenLocked() {
        return note("These apply once it's locked again. Until then, anyone and anything can use it.");
    }

    static Component nowLocked(String noun) {
        return good("This " + noun + " is now locked.");
    }

    static Component nowUnlocked(String noun) {
        return good("This " + noun + " is now unlocked. Anyone can open or break it, and hoppers and copper golems"
                + " can use it.");
    }

    static Component already(String noun, boolean locked) {
        return note("This " + noun + " is already " + (locked ? "locked" : "unlocked") + ".");
    }

    static Component allowed(String noun, String player) {
        return good(player + " can now use this " + noun + ".");
    }

    static Component alreadyAllowed(String noun, String player) {
        return note(player + " can already use this " + noun + ".");
    }

    static Component removed(String noun, String player) {
        return good(player + " can no longer use this " + noun + ".");
    }

    static Component wasntAllowed(String player) {
        return note(player + " isn't on the allow list.");
    }

    static Component isOwner(String noun, String player) {
        return note(player + " owns this " + noun + ".");
    }

    static Component unknownPlayer(String name) {
        return bad("No player named " + name + " has joined this server.");
    }

    static Component hoppers(String noun, boolean on) {
        return good(on ? "Hoppers can now take items out of this " + noun + "."
                : "Hoppers can no longer take items out of this " + noun + ". They can still put items in.");
    }

    static Component golems(String noun, boolean on) {
        return good("Copper golems can " + (on ? "now" : "no longer") + " use this " + noun + ".");
    }

    static Component playersOnly() {
        return bad("Only a player can use /chest.");
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    private static Component good(String text) {
        return Component.text(text, NamedTextColor.GREEN);
    }

    private static Component note(String text) {
        return Component.text(text, NamedTextColor.YELLOW);
    }

    private static Component bad(String text) {
        return Component.text(text, NamedTextColor.RED);
    }
}
