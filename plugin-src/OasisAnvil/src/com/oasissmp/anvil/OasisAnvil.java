package com.oasissmp.anvil;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * An anvil job that would cost 40 levels or more costs 39 instead of being
 * refused as "Too Expensive!". Jobs under 40 cost what they always did.
 *
 * <p>Two limits refuse such a job. The server empties the result at the
 * anvil's maximum repair cost, which is lifted as each anvil opens. The client
 * shows "Too Expensive!" and won't hand over the result at 40 or more whatever
 * the server says, so the cost is brought under it once the result is made.
 */
public final class OasisAnvil extends JavaPlugin implements Listener {

    private static final int MOST_CHARGED = 39;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getView() instanceof AnvilView anvil) {
            anvil.setMaximumRepairCost(Integer.MAX_VALUE);
        }
    }

    @EventHandler
    public void onPrepare(PrepareAnvilEvent event) {
        AnvilView anvil = event.getView();
        if (anvil.getRepairCost() > MOST_CHARGED) {
            anvil.setRepairCost(MOST_CHARGED);
        }
    }
}
