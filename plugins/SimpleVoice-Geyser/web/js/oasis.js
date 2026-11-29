// The voice page's own behaviour, beside the plugin's scripts: the website's
// sky for the visitor's hour, the edition question remembered for their next
// visit, the password's show/hide button, and echo cancellation on the
// microphone.
import { skyFor } from "../site/sky.js";

// The plugin captures the microphone with echo cancellation off, so everyone
// hears their own voice back from a player on speakers, which players' parents
// may want them on rather than headphones. Its noise suppression and automatic
// gain control stay off: upstream turned all three off for a robotic-sounding
// voice (SimpleVoice-Geyser pull request 52), and the echo canceller suppresses
// leftover echo on its own.
const getUserMedia = navigator.mediaDevices?.getUserMedia?.bind(navigator.mediaDevices);
if (getUserMedia) {
  navigator.mediaDevices.getUserMedia = (constraints) =>
    getUserMedia(
      constraints?.audio && typeof constraints.audio === "object"
        ? { ...constraints, audio: { ...constraints.audio, echoCancellation: true } }
        : constraints,
    );
}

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
