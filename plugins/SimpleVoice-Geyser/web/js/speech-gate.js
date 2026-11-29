// The voice page's speech gate. The plugin sends the microphone whenever it is
// loud enough, so a player on speakers sends their game, clicks and
// notifications even while silent: the browser's echo canceller removes only
// what the browser itself plays. The gate scores every 10 ms of the microphone
// with RNNoise's speech detector, hands the plugin silence while nobody is
// talking, and RNNoise's denoised audio while someone is.
//
// The plugin makes its AudioContext and loads its own worklets at page load,
// then at every Start awaits the context's resume() before opening the
// microphone and connecting it, through createMediaStreamSource(), to its
// mic-capture worklet. The gate loads in that resume() and stands in for the
// source node. Wherever it can't load, the microphone is left as the plugin
// has it.
//
// oasisGate in the console shows and changes its settings live, as in
// `oasisGate.open = 0.6` or `oasisGate.bypass = true`; `oasisGate.log = true`
// logs what it sees four times a second.

const SAMPLE_RATE = 48000;
const WORKLET_URL = new URL("speech-gate-worklet.js", import.meta.url).href;
// The same RNNoise built with and without SIMD; the SIMD build took about two
// thirds of the time per frame (measured in Node on a MacBook Air).
const WASM_URLS = {
  simd: new URL("../vendor/rnnoise_simd.wasm", import.meta.url),
  plain: new URL("../vendor/rnnoise.wasm", import.meta.url),
};
// wasm-feature-detect's SIMD test.
const SIMD_PROBE = new Uint8Array([
  0, 97, 115, 109, 1, 0, 0, 0, 1, 5, 1, 96, 0, 1, 123, 3, 2, 1, 0, 10, 10, 1, 8, 0, 65, 0, 253, 15, 253, 98, 11,
]);

export const DEFAULT_SETTINGS = Object.freeze({
  // The smoothed speech probability that opens the gate, and the one below
  // which it starts counting down holdMs to close.
  open: 0.7,
  close: 0.4,
  holdMs: 300,
  // The time constant of the smoothing of RNNoise's per-frame probability.
  smoothingMs: 20,
  denoise: true,
  bypass: false,
  log: false,
});

export function installSpeechGate() {
  const settings = { ...DEFAULT_SETTINGS };
  const gates = new Set();
  const readyContexts = new WeakSet();
  // A context can register the gate's processor only once, so its module is
  // loaded again only if loading it failed.
  const moduleLoads = new WeakMap();
  let wasmBytes = null;

  const loadModule = (context) => {
    if (!moduleLoads.has(context)) {
      const load = context.audioWorklet.addModule(WORKLET_URL);
      load.catch(() => moduleLoads.delete(context));
      moduleLoads.set(context, load);
    }
    return moduleLoads.get(context);
  };

  const originalResume = AudioContext.prototype.resume;
  AudioContext.prototype.resume = async function (...args) {
    await originalResume.apply(this, args);
    if (this.sampleRate !== SAMPLE_RATE || readyContexts.has(this)) return;
    // A failed load is tried again at the next Start.
    try {
      const [bytes] = await Promise.all([wasmBytes ?? fetchWasm(), loadModule(this)]);
      wasmBytes = bytes;
      readyContexts.add(this);
    } catch (error) {
      console.error("[gate] couldn't load the speech gate; the microphone is sent as before:", error);
    }
  };

  const originalCreateSource = AudioContext.prototype.createMediaStreamSource;
  AudioContext.prototype.createMediaStreamSource = function (stream) {
    const source = originalCreateSource.call(this, stream);
    if (!readyContexts.has(this)) return source;

    const gate = new AudioWorkletNode(this, "oasis-speech-gate", {
      numberOfInputs: 1,
      numberOfOutputs: 1,
      outputChannelCount: [1],
      channelCount: 1,
      channelCountMode: "explicit",
      processorOptions: { wasmBytes, settings: { ...settings } },
    });
    source.connect(gate);
    gates.add(gate);
    gate.port.onmessage = ({ data }) => {
      if (data.error) console.error("[gate] RNNoise failed; the microphone is sent ungated:", data.error);
      else if (settings.log) console.log(describe(data.stats));
    };
    // The plugin disconnects what this returned when it lets go of the
    // microphone, which is when the gate goes too.
    const disconnect = gate.disconnect.bind(gate);
    gate.disconnect = (...args) => {
      if (args.length === 0) {
        source.disconnect();
        gates.delete(gate);
        gate.port.postMessage("stop");
      }
      return disconnect(...args);
    };
    return gate;
  };

  window.oasisGate = settingsConsole(settings, () => {
    for (const gate of gates) gate.port.postMessage({ settings: { ...settings } });
  });
}

async function fetchWasm() {
  const response = await fetch(WebAssembly.validate(SIMD_PROBE) ? WASM_URLS.simd : WASM_URLS.plain);
  if (!response.ok) throw new Error(`HTTP ${response.status} for ${response.url}`);
  return response.arrayBuffer();
}

function describe(stats) {
  const percent = (n, of) => `${Math.round((100 * n) / Math.max(of, 1))}%`;
  const meanP = stats.sumP / Math.max(stats.scored, 1);
  return (
    `[gate] speech p max ${stats.maxP.toFixed(2)} mean ${meanP.toFixed(2)}` +
    ` | mic energy peak ${stats.peakEnergy.toExponential(1)}, over plugin threshold ${percent(stats.loudBlocks, stats.blocks)}` +
    ` | gate open ${percent(stats.passingFrames, stats.frames)}${stats.scored ? "" : " (RNNoise loading)"}`
  );
}

// An object whose properties are the settings, each change applied at once.
export function settingsConsole(settings, applied) {
  const api = { status: () => ({ ...settings }) };
  for (const key of Object.keys(settings)) {
    Object.defineProperty(api, key, {
      enumerable: true,
      get: () => settings[key],
      set: (value) => {
        if (typeof value !== typeof settings[key] || (typeof value === "number" && !Number.isFinite(value))) {
          console.warn(`[gate] ${key} must be a ${typeof settings[key]}`);
          return;
        }
        settings[key] = value;
        applied();
      },
    });
  }
  return api;
}
