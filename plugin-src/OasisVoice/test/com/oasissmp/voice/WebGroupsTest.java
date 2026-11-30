package com.oasissmp.voice;

import de.maxhenkel.voicechat.api.Group;
import io.github.theodoremeyer.simplevoicegeyser.shadow.json.JSONArray;
import io.github.theodoremeyer.simplevoicegeyser.shadow.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Checks the voice page's {@code groups} packet has the shape
 * SimpleVoice-Geyser's own web groups are to send.
 */
public final class WebGroupsTest {

    private WebGroupsTest() { }

    private record TestGroup(String getName, Group.Type getType, boolean hasPassword, UUID getId)
            implements Group {
        TestGroup(String name, Group.Type type) {
            this(name, type, false, UUID.randomUUID());
        }

        @Override
        public boolean isPersistent() {
            return true;
        }

        @Override
        public boolean isHidden() {
            return false;
        }
    }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        Group staff = new TestGroup("Staff VC", Group.Type.NORMAL);
        Group everyone = new TestGroup("Group VC", Group.Type.OPEN);
        Group quiet = new TestGroup("quiet", Group.Type.ISOLATED);
        UUID self = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        JSONObject out = WebGroups.groupsPacket(List.of(staff, quiet, everyone), null, List.of(), self);
        check(failures, out.similar(new JSONObject()
                .put("type", "groups")
                .put("groups", List.of(
                        new JSONObject().put("name", "Group VC").put("type", "OPEN").put("hasPassword", false),
                        new JSONObject().put("name", "quiet").put("type", "ISOLATED").put("hasPassword", false),
                        new JSONObject().put("name", "Staff VC").put("type", "NORMAL").put("hasPassword", false)))
                .put("current", JSONObject.NULL)
                .put("currentType", JSONObject.NULL)
                .put("currentHasPassword", false)
                .put("members", List.of())), "out of a group: groups sorted by name ignoring case, no current, no members, got " + out);

        JSONObject in = WebGroups.groupsPacket(List.of(everyone), everyone, List.of(
                new WebGroups.Member(other, "zed"), new WebGroups.Member(self, "Amy")), self);
        check(failures, in.get("current").equals("Group VC"), "in a group: current is its name, got " + in);
        check(failures, in.get("currentType").equals("OPEN"), "in a group: currentType is its type, got " + in);
        check(failures, in.getJSONArray("members").similar(new JSONArray(List.of(
                new JSONObject().put("uuid", self.toString()).put("name", "Amy").put("self", true),
                new JSONObject().put("uuid", other.toString()).put("name", "zed").put("self", false)))), "in a group: members sorted by name, the player marked self, got " + in);

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("voice page groups packet right");
    }

    private static void check(List<String> failures, boolean ok, String expectation) {
        if (!ok) {
            failures.add(expectation);
        }
    }
}
