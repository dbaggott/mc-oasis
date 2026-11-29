// The voice page's own behaviour, beside the plugin's scripts: the website's
// sky for the visitor's hour, the edition question remembered for their next
// visit, the password's show/hide button, and the join button's Start/Stop
// label.
//
// It leaves the plugin's microphone constraints alone: forcing
// echoCancellation on them stopped the page detecting speech in Zen on macOS.
import { skyFor } from "../site/sky.js";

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
