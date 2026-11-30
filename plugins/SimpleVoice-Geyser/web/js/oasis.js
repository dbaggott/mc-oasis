// The voice page's own behaviour, beside the plugin's scripts: the website's
// sky for the visitor's hour, the edition question remembered for their next
// visit, the password's show/hide button, the join button's Start/Stop label,
// echo cancellation and automatic gain control on the microphone, the
// speech gate on what it sends, and the voice group picker.
import { skyFor } from "../site/sky.js";
import { installSpeechGate } from "./speech-gate.js";
import { installVoiceGroups } from "./voice-groups.js";

// The plugin captures the microphone with echo cancellation off, so everyone
// hears their own voice back from a player on speakers, which players' parents
// may want them on rather than headphones. Automatic gain control comes on with
// it: the plugin sends only what its fixed-threshold voice detector calls
// speech, and in Zen (Firefox) on macOS the echo canceller alone was measured
// leaving speech below that threshold, which still applies to what the speech
// gate lets through. Noise suppression stays off, as the plugin has it: the
// speech gate's denoising does that job.
const getUserMedia = navigator.mediaDevices?.getUserMedia?.bind(navigator.mediaDevices);
if (getUserMedia) {
  navigator.mediaDevices.getUserMedia = (constraints) =>
    getUserMedia(
      constraints?.audio && typeof constraints.audio === "object"
        ? { ...constraints, audio: { ...constraints.audio, echoCancellation: true, autoGainControl: true } }
        : constraints,
    );
}

const transmitMode = document.getElementById("transmit-mode");
const speechGate = installSpeechGate({ isPushToTalk: () => transmitMode.value === "ptt" });
transmitMode.addEventListener("change", speechGate.refresh);

installVoiceGroups({
  field: document.getElementById("voice-group-field"),
  select: document.getElementById("voice-group"),
  hint: document.getElementById("voice-group-hint"),
  members: document.getElementById("voice-group-members"),
});

document.documentElement.dataset.sky = skyFor(
  new URLSearchParams(location.search).get("sky"),
  new Date().getHours(),
);

// Storage can be refused, as in some private windows; the question is then
// just asked again.
const EDITION_KEY = "oasis-voice-edition";
try {
  const saved = localStorage.getItem(EDITION_KEY);
  const choice = document.querySelector(`[name="edition"][value="${CSS.escape(saved ?? "")}"]`);
  if (choice) choice.checked = true;
} catch {}
for (const choice of document.querySelectorAll('[name="edition"]')) {
  choice.addEventListener("change", () => {
    try {
      localStorage.setItem(EDITION_KEY, choice.value);
    } catch {}
  });
}

// The join button's label. The plugin's script writes its own on every join
// and leave, so ours is put back whenever it does, or the page's connected
// state changes.
const joinButton = document.querySelector('[data-svg="form.join"]');
const relabel = () => {
  const label = document.body.classList.contains("connected") ? "Stop" : "Start";
  if (joinButton.textContent !== label) joinButton.textContent = label;
};
new MutationObserver(relabel).observe(joinButton, { childList: true, characterData: true, subtree: true });
new MutationObserver(relabel).observe(document.body, { attributes: true, attributeFilter: ["class"] });

for (const button of document.querySelectorAll("button.reveal")) {
  const input = document.getElementById(button.getAttribute("aria-controls"));
  button.addEventListener("click", () => {
    const shown = input.type === "password";
    input.type = shown ? "text" : "password";
    button.setAttribute("aria-pressed", String(shown));
  });
}
