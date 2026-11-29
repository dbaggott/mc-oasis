// The voice page's speech gate (plugins/SimpleVoice-Geyser/web/js/), with a
// scripted speech score in place of RNNoise.
import assert from "node:assert/strict";
import { test } from "node:test";

// The worklet module registers its processor with the audio thread's globals.
globalThis.AudioWorkletProcessor = class {};
globalThis.registerProcessor = () => {};
const { SpeechGate, DELAY_SAMPLES } = await import("../../plugins/SimpleVoice-Geyser/web/js/speech-gate-worklet.js");
const { DEFAULT_SETTINGS, settingsConsole } = await import("../../plugins/SimpleVoice-Geyser/web/js/speech-gate.js");

const FRAME = 480;
const BLOCK = 128;

// A gate scored by `probabilityAt(frameIndex)`; null leaves it unscored. Its
// stand-in for RNNoise denoises nothing but, like RNNoise, gives back each
// frame one frame late.
function gateWith(probabilityAt, settings = {}) {
  const gate = new SpeechGate({ ...DEFAULT_SETTINGS, denoise: false, ...settings });
  let frame = 0;
  const previous = new Float32Array(FRAME);
  if (probabilityAt) {
    gate.score = (samples, denoised) => {
      denoised.set(previous);
      previous.set(samples);
      return probabilityAt(frame++);
    };
  }
  return gate;
}

function run(gate, input) {
  const output = new Float32Array(input.length);
  for (let at = 0; at < input.length; at += BLOCK) {
    gate.process(input.subarray(at, at + BLOCK), output.subarray(at, at + BLOCK));
  }
  return output;
}

// Distinct non-zero samples, so a delayed copy can be told from a shifted one.
const tone = (frames) => Float32Array.from({ length: frames * FRAME }, (_, i) => 0.1 + 0.8 * ((i * 7919) % 1000) / 1000);

test("with nobody talking, the plugin is handed exact silence", () => {
  const output = run(gateWith(() => 0), tone(100));
  assert.ok(output.every((sample) => sample === 0));
});

for (const denoise of [false, true]) {
  test(`while someone talks, the microphone passes DELAY_SAMPLES late (denoise ${denoise})`, () => {
    const input = tone(100);
    const output = run(gateWith(() => 1, { denoise }), input);
    // The first frames after the start fade in.
    for (let i = DELAY_SAMPLES + 10 * FRAME; i < input.length; i++) {
      assert.equal(output[i], input[i - DELAY_SAMPLES], `sample ${i}`);
    }
  });

  test(`the gate opens in time for the start of a phrase (denoise ${denoise})`, () => {
    const speechFrom = 50;
    const input = tone(100);
    const output = run(gateWith((frame) => (frame >= speechFrom ? 1 : 0), { denoise }), input);
    const start = speechFrom * FRAME;
    for (let i = start; i < start + 4 * FRAME; i++) {
      assert.equal(output[i + DELAY_SAMPLES], input[i], `the phrase's sample ${i - start} was cut`);
    }
  });
}

test("the gate holds open through a pause shorter than holdMs, and closes after a longer one", () => {
  const holdMs = 300;
  const pauseFrames = (ms) => ms / 10;
  const speaking = (frame) => frame < 30 || (frame >= 30 + pauseFrames(200) && frame < 80);
  const input = tone(200);
  const output = run(gateWith((frame) => (speaking(frame) ? 1 : 0), { holdMs }), input);
  const at = (frame) => output[frame * FRAME + DELAY_SAMPLES + FRAME / 2];
  assert.notEqual(at(40), 0, "closed in a 200 ms pause");
  assert.equal(at(80 + pauseFrames(holdMs) + 10), 0, "still open long after holdMs");
});

test("until RNNoise has loaded, everything passes", () => {
  const input = tone(20);
  const output = run(gateWith(null), input);
  assert.equal(output[DELAY_SAMPLES + 5 * FRAME], input[5 * FRAME]);
});

test("bypass passes what the gate would silence", () => {
  const input = tone(40);
  const output = run(gateWith(() => 0, { bypass: true }), input);
  assert.equal(output[DELAY_SAMPLES + 20 * FRAME], input[20 * FRAME]);
});

test("bypass passes the microphone itself, not RNNoise's denoised audio", () => {
  const input = tone(40);
  const output = run(gateWith(() => 0, { bypass: true, denoise: true }), input);
  assert.equal(output[DELAY_SAMPLES + 20 * FRAME], input[20 * FRAME]);
});

test("in push to talk the microphone passes untouched and undelayed", () => {
  const input = tone(20);
  const output = run(gateWith(() => 0, { pushToTalk: true, denoise: true }), input);
  assert.deepEqual(output, input);
});

test("back from push to talk, the gate starts afresh rather than playing what it held", () => {
  const settings = { ...DEFAULT_SETTINGS, denoise: false, pushToTalk: false };
  const gate = new SpeechGate(settings);
  gate.score = () => 1;
  run(gate, tone(20));
  gate.settings = { ...settings, pushToTalk: true };
  run(gate, tone(5));
  gate.settings = settings;
  const output = run(gate, tone(1));
  assert.ok(output.every((sample) => sample === 0));
});

test("a gate opened with close set above open stays open for holdMs", () => {
  const output = run(gateWith(() => 0.75, { smoothingMs: 0.001, open: 0.7, close: 0.8 }), tone(60));
  const at = (frame) => output[frame * FRAME + DELAY_SAMPLES + FRAME / 2];
  assert.notEqual(at(10), 0);
  assert.notEqual(at(20), 0);
});

test("with denoise on, an open gate passes RNNoise's denoised audio", () => {
  const gate = gateWith(() => 1, { denoise: true });
  const score = gate.score;
  gate.score = (samples, denoised) => {
    const probability = score(samples, denoised);
    denoised.fill(0.5);
    return probability;
  };
  const output = run(gate, tone(40));
  assert.equal(output[DELAY_SAMPLES + 20 * FRAME], 0.5);
});

test("a setting changed from the console applies at once, and a wrongly typed one is refused", () => {
  const settings = { ...DEFAULT_SETTINGS };
  let applied = 0;
  const api = settingsConsole(settings, () => applied++);
  const warn = console.warn;
  console.warn = () => {};
  try {
    api.open = 0.6;
    api.open = "high";
    api.holdMs = Number.NaN;
  } finally {
    console.warn = warn;
  }
  assert.equal(settings.open, 0.6);
  assert.equal(settings.holdMs, DEFAULT_SETTINGS.holdMs);
  assert.equal(applied, 1);
});
