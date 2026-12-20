package com.oasissmp.voice;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.Packet;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.PacketHandler;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import io.github.theodoremeyer.simplevoicegeyser.shadow.json.JSONArray;
import io.github.theodoremeyer.simplevoicegeyser.shadow.json.JSONObject;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Lets a player on SimpleVoice-Geyser's voice page join and leave the voice
 * groups they may join, which its 0.1.5 page and websocket can't. The page
 * speaks the protocol SimpleVoice-Geyser's own web groups are to have
 * (docs/api/protocol.md in https://github.com/TheodoreMeyer/SimpleVoice-Geyser/pull/105):
 * the server pushes {@code groups}, the page sends {@code join_group} and
 * {@code leave_group}. A SimpleVoice-Geyser that handles those itself replaces
 * this class, and the page keeps working.
 *
 * <p>Unlike that protocol's list, this one leaves out a group the player can't
 * join: one with a password, which the page has no field for, a hidden one,
 * and one OasisVoice refuses them.
 *
 * <p>The only class that touches SimpleVoice-Geyser: OasisVoice uses it only
 * when SimpleVoice-Geyser is loaded, and runs without it.
 */
final class WebGroups {

    // What SimpleVoice-Geyser's own group joining asks for. Leaving asks for nothing.
    private static final String JOIN_PERMISSION = "svg.vc.group.join";

    // Ticks between checks for a list that changed: another player joining
    // a group, a permission changing, a page connecting.
    private static final long REFRESH_TICKS = 10;

    record Member(UUID uuid, String name) { }

    // The list last sent to a player, and to which of their connections: one
    // that reconnects gets it again.
    private record Sent(SvgConnection connection, String packet) { }

    private record Request(SvgConnection connection, String name) { }

    private final JavaPlugin plugin;
    private final BiPredicate<Player, Group> admits;
    private final Map<UUID, Sent> sent = new HashMap<>();
    // SimpleVoice-Geyser's sends block until the page takes them, so they go
    // out here rather than on the server's thread, one at a time and in order.
    private final ExecutorService sender = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("OasisVoice voice page groups").daemon().factory());
    // Null until Simple Voice Chat's voice server starts.
    private volatile VoicechatServerApi voicechat;

    private WebGroups(JavaPlugin plugin, BiPredicate<Player, Group> admits) {
        this.plugin = plugin;
        this.admits = admits;
    }

    /**
     * Adds {@code join_group} and {@code leave_group} to SimpleVoice-Geyser's
     * websocket and starts pushing each page its list once the voice server
     * starts. Called as OasisVoice enables, before any player can be online to
     * send them. SimpleVoice-Geyser offers no way to add a packet, so its
     * handler is reached by reflection; a SimpleVoice-Geyser without it fails here.
     */
    static WebGroups register(JavaPlugin plugin, BiPredicate<Player, Group> admits)
            throws ReflectiveOperationException {
        Field field = JettyWebSocket.class.getDeclaredField("packetHandler");
        field.setAccessible(true);
        PacketHandler handler = (PacketHandler) field.get(null);
        WebGroups groups = new WebGroups(plugin, admits);
        handler.register(groups.packet("join_group", groups::join));
        handler.register(groups.packet("leave_group", groups::leave));
        plugin.getServer().getScheduler().runTaskTimer(plugin, groups::refresh, REFRESH_TICKS, REFRESH_TICKS);
        plugin.getLogger().info("The voice page can join and leave voice groups");
        return groups;
    }

    void voicechatStarted(VoicechatServerApi voicechat) {
        this.voicechat = voicechat;
    }

    void stop() {
        sender.shutdownNow();
    }

    // SimpleVoice-Geyser handles packets on its websocket's threads; the
    // request is carried out on the server's.
    private Packet packet(String type, BiFunction<Player, Request, String> action) {
        return new Packet() {
            @Override
            public String getType() {
                return type;
            }

            @Override
            public void handle(JettyWebSocket socket, JSONObject json) {
                SvgConnection connection = socket.getConnection();
                if (connection == null || !connection.isAuthenticated()) {
                    socket.sendRaw(ConnectionStates.MessageType.ERROR, "Access Denied: Not authenticated.", false);
                    return;
                }
                Request request = new Request(connection, json.optString("name", "").trim());
                plugin.getServer().getScheduler().runTask(plugin, () -> carryOut(action, request));
            }
        };
    }

    // Whatever the outcome, the page gets the list back, after the error if
    // there is one: its picker waits for the list.
    private void carryOut(BiFunction<Player, Request, String> action, Request request) {
        Player player = plugin.getServer().getPlayer(request.connection().getUuid());
        if (player == null || voicechat == null) {
            // Gone from the game, and SimpleVoice-Geyser closes their page's
            // connection; or no voice server, so no page has been let in.
            return;
        }
        String error = action.apply(player, request);
        JSONObject packet = packetFor(player);
        sent.put(player.getUniqueId(), new Sent(request.connection(), packet.toString()));
        sender.execute(() -> {
            if (error != null) {
                request.connection().sendError(error, false);
            }
            request.connection().sendJson(packet);
        });
    }

    // The error to show the page, or null once the player is in the group.
    private String join(Player player, Request request) {
        if (!player.hasPermission(JOIN_PERMISSION)) {
            return "You can't join voice groups.";
        }
        Group group = joinable(player).stream()
                .filter(candidate -> candidate.getName().equals(request.name()))
                .findFirst().orElse(null);
        VoicechatConnection voice = voicechat.getConnectionOf(player.getUniqueId());
        if (group == null || voice == null) {
            return "You can't join that group.";
        }
        voice.setGroup(group);
        // Simple Voice Chat says nothing when a listener refuses the join, and
        // a connection keeps the group it had when fetched, so a fresh one
        // says whether the join took.
        VoicechatConnection after = voicechat.getConnectionOf(player.getUniqueId());
        return after != null && isIn(after, group) ? null : "You can't join that group.";
    }

    private String leave(Player player, Request request) {
        VoicechatConnection voice = voicechat.getConnectionOf(player.getUniqueId());
        if (voice != null) {
            voice.setGroup(null);
        }
        return null;
    }

    private void refresh() {
        if (voicechat == null) {
            return;
        }
        sent.keySet().removeIf(uuid -> plugin.getServer().getPlayer(uuid) == null);
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            SvgConnection connection = SvgCore.getConnectionManager().get(player.getUniqueId());
            if (connection == null || connection.isClosed() || !connection.isAuthenticated()) {
                sent.remove(player.getUniqueId());
                continue;
            }
            Sent last = sent.get(player.getUniqueId());
            JSONObject packet = packetFor(player);
            if (last == null || last.connection() != connection || !last.packet().equals(packet.toString())) {
                sent.put(player.getUniqueId(), new Sent(connection, packet.toString()));
                sender.execute(() -> connection.sendJson(packet));
            }
        }
    }

    private JSONObject packetFor(Player player) {
        VoicechatConnection voice = voicechat.getConnectionOf(player.getUniqueId());
        Group current = voice == null ? null : voice.getGroup();
        List<Member> members = new ArrayList<>();
        if (current != null) {
            for (Player other : plugin.getServer().getOnlinePlayers()) {
                VoicechatConnection theirs = voicechat.getConnectionOf(other.getUniqueId());
                if (theirs != null && isIn(theirs, current)) {
                    members.add(new Member(other.getUniqueId(), other.getName()));
                }
            }
        }
        return groupsPacket(joinable(player), current, members, player.getUniqueId());
    }

    private List<Group> joinable(Player player) {
        return voicechat.getGroups().stream()
                .filter(group -> !group.isHidden() && !group.hasPassword() && admits.test(player, group))
                .toList();
    }

    private static boolean isIn(VoicechatConnection voice, Group group) {
        Group joined = voice.getGroup();
        return joined != null && joined.getId().equals(group.getId());
    }

    /**
     * The {@code groups} packet: the groups listed, sorted by name, the one
     * the player is in, if any, and who is in it with them.
     */
    static JSONObject groupsPacket(List<Group> groups, Group current, List<Member> members, UUID self) {
        JSONArray listed = new JSONArray();
        groups.stream().sorted(Comparator.comparing(Group::getName, String.CASE_INSENSITIVE_ORDER))
                .forEach(group -> listed.put(new JSONObject()
                        .put("name", group.getName())
                        .put("type", typeName(group.getType()))
                        .put("hasPassword", group.hasPassword())));
        JSONArray in = new JSONArray();
        members.stream().sorted(Comparator.comparing(Member::name, String.CASE_INSENSITIVE_ORDER))
                .forEach(member -> in.put(new JSONObject()
                        .put("uuid", member.uuid().toString())
                        .put("name", member.name())
                        .put("self", member.uuid().equals(self))));
        return new JSONObject()
                .put("type", "groups")
                .put("groups", listed)
                .put("current", current == null ? JSONObject.NULL : current.getName())
                .put("currentType", current == null ? JSONObject.NULL : typeName(current.getType()))
                .put("currentHasPassword", current != null && current.hasPassword())
                .put("members", in);
    }

    // Simple Voice Chat's types are constants of an interface, with no names of their own.
    private static String typeName(Group.Type type) {
        if (type == Group.Type.ISOLATED) {
            return "ISOLATED";
        }
        if (type == Group.Type.NORMAL) {
            return "NORMAL";
        }
        return "OPEN";
    }
}
