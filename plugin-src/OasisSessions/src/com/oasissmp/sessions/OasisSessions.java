package com.oasissmp.sessions;

import com.mojang.brigadier.Command;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Counts down to the end of the scheduled session in chat, for everyone
 * online, at the marks {@link Countdown} sets. The schedule comes from the
 * website's {@code /api/schedule}, at {@value #SCHEDULE_URL_VARIABLE} when that's
 * set, so a test server can be pointed at a schedule of its own.
 *
 * <p>Then shuts the server down ({@link AutoShutdown}), unless {@link #HOLD} is
 * there or a player with {@value #SHUTDOWN_PERMISSION} or the console has run
 * {@code /autoshutdown off} for that session.
 */
public final class OasisSessions extends JavaPlugin {

    private static final String SCHEDULE_URL_VARIABLE = "OASIS_SCHEDULE_URL";
    private static final String DEFAULT_SCHEDULE_URL = "https://www.oasis-smp.com/api/schedule";
    private static final String SHUTDOWN_PERMISSION = "oasissessions.autoshutdown";
    /** While this is in the server's folder, the image's idle stop leaves the server up too. */
    private static final Path HOLD = Path.of(".skip-stop");
    private static final Duration FETCH_TIMEOUT = Duration.ofSeconds(5);
    private static final long TICKS_PER_SECOND = 20;
    private static final long FETCH_INTERVAL_TICKS = 60 * TICKS_PER_SECOND;

    private final Countdown countdown = new Countdown();
    private final AutoShutdown autoShutdown = new AutoShutdown(Instant.now());
    private HttpClient http;
    private HttpRequest request;
    // Written by the fetch, off the main thread; empty until a fetch succeeds.
    private volatile List<Session> sessions = List.of();
    // Whether the last fetch failed, so a run of failures is reported once.
    private volatile boolean failing;

    @Override
    public void onEnable() {
        String configured = System.getenv(SCHEDULE_URL_VARIABLE);
        URI url = URI.create(configured == null || configured.isBlank() ? DEFAULT_SCHEDULE_URL : configured);
        http = HttpClient.newBuilder().connectTimeout(FETCH_TIMEOUT).build();
        request = HttpRequest.newBuilder(url).timeout(FETCH_TIMEOUT).GET().build();
        getLogger().info("Reading the session schedule from " + url);
        getServer().getScheduler().runTaskTimerAsynchronously(this, this::fetch, 0, FETCH_INTERVAL_TICKS);
        getServer().getScheduler().runTaskTimer(this, this::tick, TICKS_PER_SECOND, TICKS_PER_SECOND);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(Commands.literal("autoshutdown")
                        // Players need the permission even to see it; the console doesn't.
                        .requires(source -> !(source.getSender() instanceof Player)
                                || source.getSender().hasPermission(SHUTDOWN_PERMISSION))
                        .executes(context -> report(context.getSource()))
                        .then(Commands.literal("on").executes(context -> turn(true, context.getSource())))
                        .then(Commands.literal("off").executes(context -> turn(false, context.getSource())))
                        .build(), "Turns the shutdown after this session on or off"));
    }

    @Override
    public void onDisable() {
        if (http != null) {
            http.shutdownNow();
        }
    }

    private void fetch() {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("answered " + response.statusCode());
            }
            sessions = Session.parseAll(response.body());
            if (failing) {
                failing = false;
                getLogger().info("Fetched the session schedule again");
            }
        } catch (IOException | IllegalArgumentException e) {
            // Not while the plugin stops: shutting the client down fails a fetch in progress.
            if (!failing && isEnabled()) {
                failing = true;
                getLogger().warning("Couldn't fetch the session schedule from " + request.uri()
                        + "; counting down from the last one fetched, if any, until a fetch succeeds: " + e);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void tick() {
        Instant now = Instant.now();
        List<Session> current = sessions;
        for (int minutes : countdown.due(now, current)) {
            announce(Countdown.message(minutes));
        }
        autoShutdown.check(now, current, Files.exists(HOLD)).ifPresent(step -> {
            switch (step) {
                case AutoShutdown.Warn(long minutes) -> announce("The server shuts down in " + minutes
                        + (minutes == 1 ? " minute" : " minutes"));
                case AutoShutdown.Cancel() -> announce("The server is no longer shutting down");
                case AutoShutdown.ShutDown() -> {
                    getLogger().info("Shutting the server down after the session");
                    getServer().shutdown();
                }
            }
        });
    }

    // Messages go to a sender as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't on the class path.

    private void announce(String message) {
        Component line = Component.text(message, NamedTextColor.GOLD);
        for (Player player : getServer().getOnlinePlayers()) {
            ((Audience) player).sendMessage(line);
        }
        getLogger().info(message);
    }

    private int turn(boolean on, CommandSourceStack source) {
        autoShutdown.next(Instant.now(), sessions).ifPresent(block -> {
            if (on) {
                autoShutdown.turnOn();
            } else {
                autoShutdown.turnOff(block);
            }
            getLogger().info(source.getSender().getName() + " turned auto-shutdown " + (on ? "on" : "off")
                    + " for the session ending at " + block.end());
        });
        return report(source);
    }

    private int report(CommandSourceStack source) {
        Audience sender = source.getSender();
        Instant now = Instant.now();
        Optional<Countdown.Block> next = autoShutdown.next(now, sessions);
        if (next.isEmpty()) {
            sender.sendMessage(Component.text("There's no scheduled session to shut down after.", NamedTextColor.RED));
            return 0;
        }
        Countdown.Block block = next.get();
        if (!autoShutdown.isOn(block)) {
            sender.sendMessage(Component.text("Auto-shutdown is off for this session.", NamedTextColor.GREEN));
        } else if (Files.exists(HOLD)) {
            sender.sendMessage(Component.text("Auto-shutdown is on, but the server is being held up (" + HOLD
                    + "), so it won't shut down.", NamedTextColor.GREEN));
        } else {
            Duration left = Duration.between(now, autoShutdown.at(block, now));
            sender.sendMessage(Component.text("Auto-shutdown is on: the server shuts down in " + left.toHours() + "h "
                    + left.toMinutesPart() + "m.", NamedTextColor.GREEN));
        }
        return Command.SINGLE_SUCCESS;
    }
}
