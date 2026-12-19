package com.oasissmp.restrictions;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The {@link Restriction}s staff put on a player, or everyone: {@link Silencing}
 * and {@link Freezing}.
 */
public final class OasisRestrictions extends JavaPlugin {

    @Override
    public void onEnable() {
        Silencing silencing = new Silencing(this);
        Freezing freezing = new Freezing(this);
        getServer().getPluginManager().registerEvents(silencing, this);
        getServer().getPluginManager().registerEvents(freezing, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(silencing.restriction().command("silence", true),
                    "Silences chat and voice chat for a player, or everyone, except moderators and owners");
            event.registrar().register(silencing.restriction().command("unsilence", false),
                    "Unsilences chat and voice chat for a player, or everyone");
            event.registrar().register(freezing.restriction().command("freeze", true),
                    "Freezes a player, or everyone, except moderators and owners");
            event.registrar().register(freezing.restriction().command("unfreeze", false),
                    "Unfreezes a player, or everyone");
        });
        BukkitVoicechatService service = getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            throw new IllegalStateException("Simple Voice Chat's service isn't registered");
        }
        service.registerPlugin(silencing);
    }
}
