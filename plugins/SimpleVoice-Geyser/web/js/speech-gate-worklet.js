// The voice page's speech gate, in the audio thread: speech-gate.js puts it
// between the microphone and the plugin's mic-capture worklet.

// RNNoise's frame: 10 ms at 48 kHz.
const FRAME = 480;
const FRAME_MS = 10;
// Audio waits this many frames behind the newest speech score, so the gate
// opens before the start of a word rather than partway into it. Each frame is
// another 10 ms of delay on the player's voice. In a recording made on
// speakers, the gate opened 40 to 60 ms into each phrase (observed on one
// voice and microphone).
const LOOKAHEAD_FRAMES = 5;
// How far behind the microphone the gate's output runs: the lookahead, plus
// one frame for collecting 480 samples from the audio thread's 128-sample
// blocks.
export const DELAY_SAMPLES = FRAME * (LOOKAHEAD_FRAMES + 1);
// RNNoise's denoised frame carries the audio of the frame before the one it
// scored (its synthesis overlaps each frame with the last), so every frame
// is queued that one frame late, denoised or not.
const QUEUED_FRAMES = LOOKAHEAD_FRAMES - 1;
// The mean square at which the plugin's mic-capture worklet calls a
// 128-sample block speech.
const PLUGIN_SPEECH_ENERGY = 0.00008;
const REPORT_FRAMES = 25;

// RNNoise's wasm, as @shiguredo/rnnoise-wasm builds it, imports only these
// three functions and exports its own memory, so it runs without the
// emscripten glue that package wraps it in.
export async function instantiateRnnoise(bytes) {
  let memory;
  const { instance } = await WebAssembly.instantiate(bytes, {
    env: {
      emscripten_memcpy_big: (dest, src, num) => {
        new Uint8Array(memory.buffer).copyWithin(dest, src, src + num);
      },
      emscripten_resize_heap: (requested) => {
        try {
          memory.grow(Math.ceil(((requested >>> 0) - memory.buffer.byteLength) / 65536));
          return 1;
        } catch {
          return 0;
        }
      },
      __assert_fail: () => {
        throw new Error("RNNoise assertion failed");
      },
    },
  });
  const wasm = instance.exports;
  memory = wasm.memory;
  wasm.emscripten_stack_init();
  wasm.__wasm_call_ctors();
  if (wasm.rnnoise_get_frame_size() !== FRAME) throw new Error("RNNoise's frame isn't 480 samples");
  const state = wasm.rnnoise_create(0);
  const inPtr = wasm.malloc(FRAME * 4);
  const outPtr = wasm.malloc(FRAME * 4);
  // Views on the wasm memory, made again only when the memory grows, which
  // replaces its buffer.
  let input;
  let output;
  // Returns RNNoise's speech probability for the frame and writes the frame
  // with what isn't speech suppressed into `denoised`. RNNoise works on
  // 16-bit-range floats; the Web Audio API's are -1..1.
  return (frame, denoised) => {
    if (input?.buffer !== memory.buffer) {
      input = new Float32Array(memory.buffer, inPtr, FRAME);
      output = new Float32Array(memory.buffer, outPtr, FRAME);
    }
    for (let i = 0; i < FRAME; i++) input[i] = frame[i] * 32767;
    const probability = wasm.rnnoise_process_frame(state, outPtr, inPtr);
    for (let i = 0; i < FRAME; i++) denoised[i] = output[i] / 32767;
    return probability;
  };
}

// Takes the microphone in 128-sample blocks and gives back the same audio,
// DELAY_SAMPLES later, silenced wherever the smoothed speech probability says
// nobody is talking. Until it has a scorer, and while bypassed, it passes
// everything; in push to talk, where the player decides when to talk, it
// passes the microphone untouched and undelayed.
export class SpeechGate {
  constructor(settings) {
    this.settings = settings;
    this.score = null;
    this.failed = false;
    this.onReport = () => {};
    this.frame = new Float32Array(FRAME);
    this.previousFrame = new Float32Array(FRAME);
    this.denoised = new Float32Array(FRAME);
    // Frames waiting out the lookahead, and the spare buffers they're copied
    // into, so the audio thread allocates nothing as it runs.
    this.pending = [];
    this.spare = Array.from({ length: QUEUED_FRAMES + 1 }, () => new Float32Array(FRAME));
    this.ring = new Float32Array(8192);
    this.reset();
    this.resetStats();
  }

  // Back to the start: DELAY_SAMPLES of silence ahead of the microphone's
  // first sample, one frame of it the empty frame before the first, and the
  // gate closed.
  reset() {
    this.frameFill = 0;
    this.previousFrame.fill(0);
    this.spare.push(...this.pending);
    this.pending = [];
    this.ringRead = 0;
    this.ringCount = DELAY_SAMPLES - FRAME;
    this.ring.fill(0, 0, this.ringCount);
    this.gain = 0;
    this.smoothed = 0;
    this.isOpen = false;
    this.holdLeftMs = 0;
    this.passedThrough = false;
  }

  process(input, output) {
    if (this.settings.pushToTalk) {
      output.set(input);
      this.passedThrough = true;
      return;
    }
    if (this.passedThrough) this.reset();

    this.stats.blocks++;
    const energy = meanSquare(input);
    if (energy > PLUGIN_SPEECH_ENERGY) this.stats.loudBlocks++;
    this.stats.peakEnergy = Math.max(this.stats.peakEnergy, energy);

    for (let i = 0; i < input.length; i++) {
      this.frame[this.frameFill++] = input[i];
      if (this.frameFill === FRAME) {
        this.frameFill = 0;
        this.processFrame();
      }
    }
    this.readRing(output);
    if (meanSquare(output) > PLUGIN_SPEECH_ENERGY) this.stats.loudSentBlocks++;
  }

  processFrame() {
    const probability = this.score ? this.score(this.frame, this.denoised) : null;
    if (probability !== null) this.updateGate(probability);

    const passing = this.isOpen || this.settings.bypass || probability === null;
    const useDenoised = this.settings.denoise && !this.settings.bypass && probability !== null;
    const queued = this.spare.pop();
    queued.set(useDenoised ? this.denoised : this.previousFrame);
    this.previousFrame.set(this.frame);
    this.pending.push(queued);
    if (this.pending.length > QUEUED_FRAMES) {
      const due = this.pending.shift();
      this.writeRing(due, passing ? 1 : 0);
      this.spare.push(due);
    }

    const stats = this.stats;
    stats.frames++;
    if (probability !== null) {
      stats.scored++;
      stats.sumP += probability;
      stats.maxP = Math.max(stats.maxP, probability);
    }
    if (passing) stats.passingFrames++;
    if (stats.frames === REPORT_FRAMES) {
      this.onReport({ ...stats, failed: this.failed });
      this.resetStats();
    }
  }

  updateGate(probability) {
    const s = this.settings;
    const keep = Math.exp(-FRAME_MS / s.smoothingMs);
    this.smoothed = keep * this.smoothed + (1 - keep) * probability;
    if (!this.isOpen && this.smoothed >= s.open) {
      this.isOpen = true;
      this.holdLeftMs = s.holdMs;
    }
    if (!this.isOpen) return;
    if (this.smoothed >= s.close) this.holdLeftMs = s.holdMs;
    else if ((this.holdLeftMs -= FRAME_MS) <= 0) this.isOpen = false;
  }

  // Ramps the gain across the frame, so opening and closing don't click.
  writeRing(samples, targetGain) {
    const size = this.ring.length;
    let at = (this.ringRead + this.ringCount) % size;
    for (let i = 0; i < FRAME; i++) {
      this.ring[at] = samples[i] * (this.gain + ((targetGain - this.gain) * (i + 1)) / FRAME);
      at = (at + 1) % size;
    }
    this.gain = targetGain;
    this.ringCount += FRAME;
  }

  readRing(output) {
    const size = this.ring.length;
    const n = Math.min(output.length, this.ringCount);
    for (let i = 0; i < n; i++) output[i] = this.ring[(this.ringRead + i) % size];
    output.fill(0, n);
    this.ringRead = (this.ringRead + n) % size;
    this.ringCount -= n;
  }

  resetStats() {
    this.stats = {
      frames: 0,
      scored: 0,
      maxP: 0,
      sumP: 0,
      passingFrames: 0,
      blocks: 0,
      loudBlocks: 0,
      loudSentBlocks: 0,
      peakEnergy: 0,
    };
  }
}

function meanSquare(samples) {
  let sum = 0;
  for (let i = 0; i < samples.length; i++) sum += samples[i] * samples[i];
  return sum / samples.length;
}

class SpeechGateProcessor extends AudioWorkletProcessor {
  constructor({ processorOptions: { wasmBytes, settings } }) {
    super();
    this.gate = new SpeechGate(settings);
    this.gate.onReport = (stats) => this.port.postMessage({ stats });
    this.stopped = false;
    this.port.onmessage = ({ data }) => {
      if (data === "stop") this.stopped = true;
      else this.gate.settings = data.settings;
    };
    instantiateRnnoise(wasmBytes).then(
      (score) => {
        this.gate.score = score;
      },
      (error) => {
        this.gate.failed = true;
        this.port.postMessage({ error: String(error) });
      },
    );
  }

  process(inputs, outputs) {
    if (this.stopped) return false;
    const input = inputs[0]?.[0];
    if (input) this.gate.process(input, outputs[0][0]);
    return true;
  }
}

registerProcessor("oasis-speech-gate", SpeechGateProcessor);
