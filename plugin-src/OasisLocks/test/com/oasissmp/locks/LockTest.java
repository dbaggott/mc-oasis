package com.oasissmp.locks;

import java.util.Set;
import java.util.UUID;
import org.bukkit.block.BlockFace;

/** Checks who and what a {@link Lock} lets in, and where a double chest's other half is. */
public final class LockTest {

    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID FRIEND = new UUID(0, 2);
    private static final UUID STRANGER = new UUID(0, 3);

    private LockTest() { }

    public static void main(String[] args) {
        Lock placed = Lock.placedBy(OWNER);
        check(placed.locked() && placed.opensFor(OWNER) && placed.breaksFor(OWNER), "its owner uses it");
        check(!placed.opensFor(STRANGER) && !placed.breaksFor(STRANGER), "nobody else does");
        check(!placed.letsHoppersTake() && !placed.letsGolemsUse(), "nor hoppers or golems");

        Lock shared = placed.withAllowed(FRIEND, true);
        check(shared.opensFor(FRIEND) && !shared.breaksFor(FRIEND), "an allowed player opens but can't break it");
        check(!shared.opensFor(STRANGER), "allowing one player allows only them");
        check(!shared.withAllowed(FRIEND, false).opensFor(FRIEND), "a removed player can't open it");

        check(placed.withHoppers(true).letsHoppersTake() && !placed.withHoppers(true).letsGolemsUse(),
                "hoppers are allowed on their own");
        check(placed.withGolems(true).letsGolemsUse() && !placed.withGolems(true).letsHoppersTake(),
                "golems are allowed on their own");

        Lock unlocked = shared.withLocked(false);
        check(unlocked.opensFor(STRANGER) && unlocked.breaksFor(STRANGER)
                && unlocked.letsHoppersTake() && unlocked.letsGolemsUse(), "unlocked, it's open to all");
        check(unlocked.withLocked(true).equals(shared) && unlocked.allowed().equals(Set.of(FRIEND)),
                "locking again brings back who was allowed");

        check(Storage.towardsOtherHalf(BlockFace.NORTH, true) == BlockFace.EAST
                && Storage.towardsOtherHalf(BlockFace.NORTH, false) == BlockFace.WEST
                && Storage.towardsOtherHalf(BlockFace.WEST, true) == BlockFace.NORTH, "halves find each other");
        System.out.println("LockTest passed");
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
