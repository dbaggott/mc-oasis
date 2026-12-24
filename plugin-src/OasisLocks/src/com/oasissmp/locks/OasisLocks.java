package com.oasissmp.locks;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Chests, barrels and shulker boxes belong to the player who placed them and
 * start locked: only their owner, the players the owner allows and staff open
 * them. The owner shares and unlocks them with {@code /chest}.
 */
public final class OasisLocks extends JavaPlugin {

    static final String STAFF_PERMISSION = "oasislocks.staff";

    @Override
    public void onEnable() {
        Storage storage = new Storage(this);
        Names names = new Names(getServer());
        getServer().getPluginManager().registerEvents(new Protection(storage, names), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar().register(
                new ChestCommand(getServer(), storage, names).node(), Messages.DESCRIPTION));
        new ExistingStorage(this, storage).lockOnce();
    }

    static boolean isStaff(Player player) {
        return player.hasPermission(STAFF_PERMISSION);
    }
}
