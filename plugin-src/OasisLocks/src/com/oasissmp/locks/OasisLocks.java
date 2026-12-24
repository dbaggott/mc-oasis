package com.oasissmp.locks;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Chests, barrels and shulker boxes belong to the player who placed them and
 * start locked: only their owner, the players the owner allows and staff open
 * them. The owner and staff share and unlock them in the {@link Menu}.
 */
public final class OasisLocks extends JavaPlugin {

    static final String STAFF_PERMISSION = "oasislocks.staff";

    @Override
    public void onEnable() {
        Storage storage = new Storage(this);
        Names names = new Names(getServer());
        getServer().getPluginManager().registerEvents(names, this);
        getServer().getPluginManager().registerEvents(new Protection(this, storage, names), this);
        getServer().getPluginManager().registerEvents(new Menu(this, storage, names), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar().register(
                new ChestCommand(storage, names).node(), Messages.DESCRIPTION));
        new ExistingStorage(this, storage).lockOnce();
    }

    static boolean isStaff(Permissible player) {
        return player.hasPermission(STAFF_PERMISSION);
    }
}
