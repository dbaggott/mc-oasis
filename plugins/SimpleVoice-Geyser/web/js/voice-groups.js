// The voice group picker, shown once the server sends the groups the player
// can join. OasisVoice adds them to the plugin's websocket in the protocol the
// plugin's own web groups are to use: the server pushes `groups` after a join
// or leave and whenever the list changes, and the page sends `join_group` and
// `leave_group`. The plugin's scripts don't pass their socket on, so this
// watches each one the page opens.

// The <select> value for no group: a group's name is never empty.
const NO_GROUP = "";

const HEARD_BY = {
  OPEN: "The group hears you wherever they are, and so do players near you.",
  NORMAL: "The group hears you wherever they are. You still hear players near you, but they don't hear you.",
  ISOLATED: "Only the group hears you, and you hear only the group.",
};

/**
 * The options to show for a `groups` packet, no group first. The player's own
 * group is among them even when the list leaves it out, as one they can't
 * join, so the picker still shows where they are.
 */
export function groupChoices(packet) {
  const names = packet.groups.map(({ name }) => name);
  if (packet.current != null && !names.includes(packet.current)) names.push(packet.current);
  return [
    { value: NO_GROUP, label: "None: just players near you" },
    ...names.map((name) => ({ value: name, label: name })),
  ];
}

/** What being in the packet's group, or in none, means for who hears whom. */
export function groupHint(packet) {
  if (packet.current == null) return "You hear players near you, and they hear you.";
  return HEARD_BY[packet.currentType] ?? HEARD_BY.OPEN;
}

/** Who else is in the player's group, or an empty string. */
export function groupMembers(packet) {
  if (packet.current == null) return "";
  const others = packet.members.filter((member) => !member.self).map((member) => member.name);
  return others.length ? `In the group with you: ${others.join(", ")}` : "Nobody else is in the group yet.";
}

/** The packet asking to be in the group the select names. */
export function requestFor(value) {
  return value === NO_GROUP ? { type: "leave_group" } : { type: "join_group", name: value };
}

// The server answers a choice with the groups, after an error if it refused
// one, which the plugin's own script shows along the top of the page.
export function installVoiceGroups({ field, select, hint, members }) {
  let socket = null;
  let shown = null;

  const show = (packet) => {
    shown = packet;
    select.replaceChildren(
      ...groupChoices(packet).map(({ value, label }) => new Option(label, value)),
    );
    select.value = packet.current ?? NO_GROUP;
    select.disabled = false;
    hint.textContent = groupHint(packet);
    members.textContent = groupMembers(packet);
    field.hidden = false;
  };

  const watch = (opened) => {
    opened.addEventListener("message", ({ data }) => {
      if (typeof data !== "string" || opened !== socket) return;
      let packet;
      try {
        packet = JSON.parse(data);
      } catch {
        return;
      }
      if (packet.type === "groups") show(packet);
    });
    opened.addEventListener("close", () => {
      if (opened === socket) field.hidden = true;
    });
  };

  select.addEventListener("change", () => {
    if (socket?.readyState !== WebSocket.OPEN) {
      if (shown) show(shown);
      return;
    }
    select.disabled = true;
    socket.send(JSON.stringify(requestFor(select.value)));
  });

  const NativeWebSocket = window.WebSocket;
  window.WebSocket = class extends NativeWebSocket {
    constructor(...args) {
      super(...args);
      if (new URL(this.url).pathname.endsWith("/ws")) {
        socket = this;
        watch(this);
      }
    }
  };
}
