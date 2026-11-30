// The voice page's group picker (plugins/SimpleVoice-Geyser/web/js/voice-groups.js),
// on a stand-in socket and elements.
import assert from "node:assert/strict";
import { test } from "node:test";

const { groupChoices, groupLines, requestFor, installVoiceGroups } = await import(
  "../../plugins/SimpleVoice-Geyser/web/js/voice-groups.js"
);

const OUT = {
  type: "groups",
  groups: [
    { name: "Group VC", type: "OPEN", hasPassword: false },
    { name: "Staff VC", type: "NORMAL", hasPassword: false },
  ],
  current: null,
  currentType: null,
  currentHasPassword: false,
  members: [],
};
const IN = {
  ...OUT,
  current: "Staff VC",
  currentType: "NORMAL",
  members: [
    { uuid: "a", name: "Amy", self: true },
    { uuid: "b", name: "Zed", self: false },
  ],
};

test("lists no group first, then each group by name", () => {
  assert.deepEqual(groupChoices(OUT), [
    { value: "", label: "None" },
    { value: "Group VC", label: "Group VC" },
    { value: "Staff VC", label: "Staff VC" },
  ]);
});

test("lists the player's own group even when it isn't one they can join", () => {
  assert.deepEqual(
    groupChoices({ ...OUT, current: "Hidden", currentType: "OPEN" }).map((choice) => choice.value),
    ["", "Group VC", "Staff VC", "Hidden"],
  );
});

test("out of a group, says the player talks with players near them", () => {
  assert.deepEqual(groupLines(OUT), ["You can talk to and hear other voice chat players near you."]);
});

test("in a group, says who they talk to and hear nearby, that they talk with the group anywhere, and who else is in it", () => {
  assert.deepEqual(groupLines({ ...IN, currentType: "OPEN" }), [
    "You can talk to and hear other voice chat players near you.",
    "You can also talk to and hear other players in this group wherever they are in the game.",
    "Also in this group: Zed.",
  ]);
  assert.equal(groupLines({ ...IN, members: [IN.members[0]] })[2], "No one else has joined this group yet.");
  assert.equal(groupLines(IN)[0], "You can hear other voice chat players near you, but they can't hear you.");
  assert.equal(
    groupLines({ ...IN, currentType: "ISOLATED" })[0],
    "You can't talk to or hear voice chat players near you who aren't in this group.",
  );
});

test("asks to join the chosen group, or to leave for none", () => {
  assert.deepEqual(requestFor("Group VC"), { type: "join_group", name: "Group VC" });
  assert.deepEqual(requestFor(""), { type: "leave_group" });
});

class FakeElement {
  hidden = true;
  disabled = false;
  textContent = "";
  value = "";
  options = [];
  #listeners = {};
  addEventListener(type, listener) {
    (this.#listeners[type] ??= []).push(listener);
  }
  dispatch(type, event = {}) {
    for (const listener of this.#listeners[type] ?? []) listener(event);
  }
  replaceChildren(...options) {
    this.options = options;
  }
}

class FakeSocket extends FakeElement {
  static OPEN = 1;
  readyState = 1;
  sent = [];
  constructor(url) {
    super();
    this.url = url;
  }
  send(data) {
    this.sent.push(JSON.parse(data));
  }
  receive(packet) {
    this.dispatch("message", { data: JSON.stringify(packet) });
  }
}

function install() {
  globalThis.window = { WebSocket: FakeSocket };
  globalThis.WebSocket = FakeSocket;
  globalThis.document = { createElement: () => ({}) };
  globalThis.Option = class {
    constructor(label, value) {
      Object.assign(this, { label, value });
    }
  };
  const page = {
    field: new FakeElement(),
    select: new FakeElement(),
    about: new FakeElement(),
  };
  installVoiceGroups(page);
  return { page, socket: new window.WebSocket("wss://voice.example/ws") };
}

test("shows the picker once the server sends the groups, with the player's own chosen", () => {
  const { page, socket } = install();
  assert.equal(page.field.hidden, true);
  socket.receive(IN);
  assert.equal(page.field.hidden, false);
  assert.deepEqual(page.select.options.map((option) => option.value), ["", "Group VC", "Staff VC"]);
  assert.equal(page.select.value, "Staff VC");
  assert.deepEqual(page.about.options.map((line) => line.textContent), groupLines(IN));
});

test("sends the choice and waits for the server's answer", () => {
  const { page, socket } = install();
  socket.receive(OUT);
  page.select.value = "Staff VC";
  page.select.dispatch("change");
  assert.deepEqual(socket.sent, [{ type: "join_group", name: "Staff VC" }]);
  assert.equal(page.select.disabled, true);

  socket.receive({ type: "error", message: "You can't join that group.", fatal: false });
  socket.receive(OUT);
  assert.equal(page.select.disabled, false);
  assert.equal(page.select.value, "");

  page.select.value = "";
  page.select.dispatch("change");
  assert.deepEqual(socket.sent.at(-1), { type: "leave_group" });
});

test("puts the choice back when the socket isn't open", () => {
  const { page, socket } = install();
  socket.receive(IN);
  socket.readyState = 3;
  page.select.value = "";
  page.select.dispatch("change");
  assert.deepEqual(socket.sent, []);
  assert.equal(page.select.value, "Staff VC");
});

test("hides the picker when the socket closes, and watches no other socket", () => {
  const { page, socket } = install();
  socket.receive(OUT);
  socket.dispatch("close");
  assert.equal(page.field.hidden, true);

  const other = new window.WebSocket("wss://voice.example/elsewhere");
  other.receive(OUT);
  assert.equal(page.field.hidden, true);
});
