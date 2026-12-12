package com.oasissmp.sessions;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Counts down to the end of the scheduled session in chat, for everyone
 * online, at the marks {@link Countdown} sets. The schedule comes from the
 * website's {@code /api/schedule}, at {@value #SCHEDULE_URL_VARIABLE} when that's
 * set, so a test server can be pointed at a schedule of its own. Never stops
 * the server.
 */
public final class OasisSessions extends JavaPlugin {

    private static final String SCHEDULE_URL_VARIABLE = "OASIS_SCHEDULE_URL";
    private static final String DEFAULT_SCHEDULE_URL = "https://www.oasis-smp.com/api/schedule";
    private static final Duration FETCH_TIMEOUT = Duration.ofSeconds(5);
    private static final long TICKS_PER_SECOND = 20;
    private static final long FETCH_INTERVAL_TICKS = 60 * TICKS_PER_SECOND;

    private final Countdown countdown = new Countdown();
    private HttpClient http;
    private HttpRequest request;
    // Written by the fetch, off the main thread; null until a fetch succeeds.
    private volatile List<Session> sessions;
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
        List<Session> current = sessions;
        if (current == null) {
            return;
        }
        for (int minutes : countdown.due(Instant.now(), current)) {
            String message = Countdown.message(minutes);
            Component line = Component.text(message, NamedTextColor.GOLD);
            // As an Audience: CommandSender's own sendMessage overloads reach for
            // BungeeCord's chat classes, which aren't on the class path.
            for (Player player : getServer().getOnlinePlayers()) {
                ((Audience) player).sendMessage(line);
            }
            getLogger().info(message);
        }
    }
}
