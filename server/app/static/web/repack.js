// Repacking player: plays MKV/MP4 files from a CORS-enabled URL in browsers without native MKV support (iPad Safari)
// by repacking them to fragmented MP4 with Mediabunny (no re-encoding) and feeding Media Source Extensions.
import {
  ALL_FORMATS,
  EncodedAudioPacketSource,
  EncodedPacketSink,
  EncodedVideoPacketSource,
  Input,
  Mp4OutputFormat,
  NullTarget,
  Output,
  UrlSource,
} from "./mediabunny.js";

export const MS = window.ManagedMediaSource || window.MediaSource;
export const sup = (type) => !!MS && MS.isTypeSupported(type);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ── repacking player ────────────────────────────────────────────────────────
function concat(parts) {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.byteLength, 0));
  let o = 0;
  for (const p of parts) {
    out.set(p, o);
    o += p.byteLength;
  }
  return out;
}

export class RepackPlayer {
  constructor(video, { log = console.log, audioSelect = null, audioLang = null } = {}) {
    this.video = video;
    this.log = log;
    this.audioLang = audioLang; // () => "en": preferred audio language (else the browser's languages)
    this.audioSelect = audioSelect;
    this.gen = 0;
    this.ops = []; // queued SourceBuffer operations, run one at a time
    this.ended = false;
    this.maxAhead = 60; // seconds buffered ahead; lowered when the browser says its buffer is full (iPhone: ~40 s)
    video.addEventListener("seeking", () => this.onSeeking());
    video.addEventListener("waiting", () => this.onWaiting());
  }

  async open(url, { startAt = 0, durationHint = null } = {}) {
    this.destroy();
    const tOpen = performance.now();
    this.input = new Input({ source: new UrlSource(url, { maxCacheSize: 48 * 1024 * 1024 }), formats: ALL_FORMATS });
    this.log("container:", await this.input.getMimeType());
    this.vTrack = await this.input.getPrimaryVideoTrack();
    if (!this.vTrack) throw new Error("No video track");
    // MKV HEVC reports "hev1"; Apple wants "hvc1" (parameter sets in the hvcC box, which these files carry). The
    // decoder config's codec string also decides the MP4 sample entry Mediabunny writes.
    this.vCodecStr = (await this.vTrack.getCodecParameterString()).replace(/^hev1\./, "hvc1.");
    this.vConfig = await this.vTrack.getDecoderConfig();
    this.vConfig = { ...this.vConfig, codec: this.vConfig.codec.replace(/^hev1\./, "hvc1.") };
    this.log(`video: ${this.vTrack.codec} ${this.vCodecStr} ${this.vTrack.displayWidth}x${this.vTrack.displayHeight}`);

    this.audioTracks = [];
    for (const t of await this.input.getAudioTracks()) {
      const cs = await t.getCodecParameterString();
      const ok = !!cs && sup(`audio/mp4; codecs="${cs}"`);
      this.audioTracks.push({ track: t, codecStr: cs, ok });
      this.log(`audio ${this.audioTracks.length - 1}: ${t.codec} ${cs} lang=${t.languageCode} "${t.name || ""}" ${ok ? "OK" : "NOT SUPPORTED"}`);
    }
    const sel = this.audioSelect;
    if (sel) sel.innerHTML = "";
    this.audioTracks.forEach((a, i) => {
      const o = document.createElement("option");
      o.value = i;
      o.disabled = !a.ok;
      o.textContent = `${a.track.languageCode || "und"} · ${a.track.codec}${a.track.name ? " · " + a.track.name : ""}${a.ok ? "" : " (unsupported)"}`;
      sel?.append(o);
    });
    const first = this.pickAudio();
    if (this.audioTracks.length && first < 0) throw new Error("No audio track this browser can play");
    if (sel) sel.value = String(Math.max(first, 0));
    await this.selectAudio(first, false);

    const mime = `video/mp4; codecs="${[this.vCodecStr, this.audio?.codecStr].filter(Boolean).join(",")}"`;
    this.log("MSE type:", mime, sup(mime) ? "supported" : "NOT SUPPORTED");
    if (!sup(mime)) throw new Error("This browser can't play " + mime);

    let duration = await this.input.getDurationFromMetadata().catch(() => null);
    if (!duration && durationHint) duration = durationHint;
    this.log("duration:", duration ? (duration / 60).toFixed(1) + " min" : "unknown");

    this.ms = new MS();
    if (window.ManagedMediaSource && this.ms instanceof window.ManagedMediaSource) {
      this.video.disableRemotePlayback = true; // required for ManagedMediaSource without an AirPlay alternative
    }
    this.objectUrl = URL.createObjectURL(this.ms);
    this.video.src = this.objectUrl;
    await new Promise((r) => this.ms.addEventListener("sourceopen", r, { once: true }));
    if (duration) this.ms.duration = duration;
    this.sb = this.ms.addSourceBuffer(mime);
    this.sb.mode = "segments";
    this.sb.addEventListener("updateend", () => {
      this.nudge();
      this.pump();
    });
    if (this.ms.streaming !== undefined) {
      // ManagedMediaSource tells us when it wants data (and may evict buffered data itself).
      this.ms.addEventListener("startstreaming", () => this.log("browser: start streaming"));
      this.ms.addEventListener("endstreaming", () => this.log("browser: enough buffered"));
    }
    this.sb.addEventListener("error", () => this.log("SourceBuffer error"));
    this.log(`ready to stream after ${((performance.now() - tOpen) / 1000).toFixed(1)}s`);
    this.video.currentTime = startAt;
    this.startPipeline(startAt);
  }

  // Default audio: a playable track in the browser's language, not a commentary; else the first playable one.
  pickAudio() {
    const iso3 = { eng: "en", fra: "fr", fre: "fr", deu: "de", ger: "de", spa: "es", ita: "it", rus: "ru",
      jpn: "ja", por: "pt", nld: "nl", dut: "nl", kor: "ko", chi: "zh", zho: "zh" };
    const norm = (c) => {
      const l = (c || "").toLowerCase();
      return iso3[l] || l.slice(0, 2);
    };
    const want = [this.audioLang?.(), ...(navigator.languages || [navigator.language || "en"])]
      .filter(Boolean).map((l) => l.slice(0, 2).toLowerCase());
    const first = want[0];
    let best = -1,
      bestScore = -1;
    this.audioTracks.forEach((a, i) => {
      if (!a.ok) return;
      const lang = norm(a.track.languageCode);
      const score = (lang === first ? 8 : want.includes(lang) ? 4 : 0) + (/comment/i.test(a.track.name || "") ? 0 : 2);
      if (score > bestScore) [best, bestScore] = [i, score];
    });
    return best;
  }

  async selectAudio(index, restart = true) {
    this.audio = index >= 0 ? this.audioTracks[index] : null;
    this.aConfig = this.audio ? await this.audio.track.getDecoderConfig() : null;
    if (restart && this.sb) {
      const mime = `video/mp4; codecs="${[this.vCodecStr, this.audio?.codecStr].filter(Boolean).join(",")}"`;
      if (this.sb.changeType) {
        await this.idle();
        this.sb.changeType(mime);
      }
      this.log("audio →", index, mime);
      this.startPipeline(this.video.currentTime, true);
    }
  }

  // SourceBuffer op queue
  enqueue(op) {
    this.ops.push(op);
    this.pump();
  }
  pump() {
    if (!this.sb || this.sb.updating || !this.ops.length) return;
    const op = this.ops.shift();
    try {
      if (op.kind === "append") {
        this.sb.appendBuffer(op.data);
        this.quotaHit = false;
      }
      else if (op.kind === "remove") this.sb.remove(op.start, op.end);
      else if (op.kind === "offset") {
        this.sb.timestampOffset = op.value;
        this.pump();
      } else if (op.kind === "eos") {
        if (this.ms.readyState === "open") this.ms.endOfStream();
        this.pump();
      }
    } catch (e) {
      if (e.name === "QuotaExceededError" && op.kind === "append") {
        // Never drop data (that leaves a hole playback stalls on): free what's been watched, or wait for the
        // playhead to move, and buffer less far ahead from now on.
        this.ops.unshift(op);
        const ct = this.video.currentTime;
        const b = this.video.buffered;
        const ahead = this.bufferedAhead();
        if (!this.quotaHit) {
          this.quotaHit = true; // shrink once per "full" episode, not on every retry while waiting
          const newMax = Math.max(8, Math.min(this.maxAhead, Math.floor(ahead * 0.8)));
          if (newMax !== this.maxAhead) this.log(`buffer full at ${ahead.toFixed(0)}s ahead: buffering ${newMax}s ahead now`);
          this.maxAhead = newMax;
        }
        if (b.length && b.start(0) < ct - 3) {
          this.ops.unshift({ kind: "remove", start: 0, end: ct - 2 });
          this.pump();
        } else {
          clearTimeout(this.quotaTimer);
          this.quotaTimer = setTimeout(() => this.pump(), 1000);
        }
      } else {
        this.log("SourceBuffer op failed:", op.kind, e.name, e.message);
      }
    }
  }
  async idle() {
    while (this.sb && (this.sb.updating || this.ops.length)) await sleep(30);
  }

  bufferedAhead() {
    const b = this.video.buffered,
      t = this.video.currentTime;
    for (let i = 0; i < b.length; i++) if (b.start(i) <= t + 0.3 && t <= b.end(i)) return b.end(i) - t;
    return 0;
  }
  isBufferedAt(t) {
    const b = this.video.buffered;
    for (let i = 0; i < b.length; i++) if (b.start(i) <= t && t < b.end(i)) return true;
    return false;
  }
  // Jump small gaps: files with B-frames start their first picture ~0.04-0.1 s after the keyframe's audio, so the
  // playhead at the exact start sits just before the buffered range and Safari waits forever.
  nudge() {
    const v = this.video;
    if (!this.sb) return false;
    const t = v.currentTime;
    if (this.isBufferedAt(t)) return false;
    const b = v.buffered;
    for (let i = 0; i < b.length; i++) {
      const s = b.start(i);
      if (s > t && s - t < 1.5) {
        this.log(`skipping gap ${t.toFixed(2)}s → ${s.toFixed(2)}s`);
        v.currentTime = s + 0.01;
        return true;
      }
    }
    return false;
  }
  // Stall recovery: if playback waits on a spot nothing is coming for (a hole, data the browser evicted, a
  // pipeline that ended or failed), restart the pipeline there.
  onWaiting() {
    if (!this.sb || this.nudge()) return;
    clearTimeout(this.stallTimer);
    this.stallTimer = setTimeout(() => {
      const v = this.video;
      if (!this.sb || v.readyState >= 3 || v.seeking || this.nudge()) return;
      const t = v.currentTime;
      if (this.isBufferedAt(t)) return;
      const b = v.buffered;
      const dataLater = b.length && b.end(b.length - 1) > t + 1.5;
      if (this.running !== this.gen || dataLater) {
        this.log(`stalled at ${t.toFixed(1)}s with nothing coming: restarting there`);
        this.startPipeline(t, true);
      }
    }, 2500);
  }
  isBuffered(t) {
    const b = this.video.buffered;
    for (let i = 0; i < b.length; i++) if (b.start(i) <= t && t < b.end(i) - 0.5) return true;
    return false;
  }

  onSeeking() {
    if (!this.sb) return;
    const t = this.video.currentTime;
    if (this.isBuffered(t)) return;
    if (this.lastStartT != null && Math.abs(t - this.lastStartT) < 0.5) return; // the pipeline already starts here
    clearTimeout(this.seekTimer);
    this.seekTimer = setTimeout(() => this.startPipeline(this.video.currentTime, true), 150);
  }

  async startPipeline(t, reset = false) {
    const gen = ++this.gen;
    const tStart = performance.now();
    this.lastStartT = t;
    if (reset) {
      this.ops = [];
      await this.idle();
      if (gen !== this.gen) return;
      if (this.video.buffered.length) this.enqueue({ kind: "remove", start: 0, end: Infinity });
    }
    const vSink = new EncodedPacketSink(this.vTrack);
    const key = (await vSink.getKeyPacket(t, { verifyKeyPackets: true })) || (await vSink.getFirstPacket());
    if (gen !== this.gen) return;
    const start = key.timestamp;
    this.log(`pipeline #${gen}: seek ${t.toFixed(1)}s → keyframe ${start.toFixed(2)}s`);

    let init = [];
    let frag = [];
    let firstFrag = true;
    const output = new Output({
      format: new Mp4OutputFormat({
        fastStart: "fragmented",
        minimumFragmentDuration: 2,
        onFtyp: (d) => init.push(d.slice()),
        onMoov: (d) => {
          init.push(d.slice());
          if (gen !== this.gen) return;
          this.enqueue({ kind: "offset", value: start });
          this.enqueue({ kind: "append", data: concat(init) });
        },
        onMoof: (d) => (frag = [d.slice()]),
        onMdat: (d) => {
          frag.push(d.slice());
          if (gen !== this.gen) return;
          this.enqueue({ kind: "append", data: concat(frag) });
          if (firstFrag) {
            firstFrag = false;
            this.log(`pipeline #${gen}: first fragment after ${((performance.now() - tStart) / 1000).toFixed(1)}s`);
          }
        },
      }),
      target: new NullTarget(),
    });
    const vSrc = new EncodedVideoPacketSource(this.vTrack.codec);
    output.addVideoTrack(vSrc);
    let aSrc = null,
      aIt = null,
      aNext = { done: true };
    if (this.audio) {
      aSrc = new EncodedAudioPacketSource(this.audio.track.codec);
      output.addAudioTrack(aSrc);
    }
    await output.start();

    this.running = gen;
    const vIt = vSink.packets(key);
    if (this.audio) {
      const aSink = new EncodedPacketSink(this.audio.track);
      const aStart = (await aSink.getPacket(start)) || (await aSink.getFirstPacket());
      aIt = aSink.packets(aStart);
      aNext = await aIt.next();
    }
    let vNext = await vIt.next();
    let vFirst = true,
      aFirst = true,
      n = 0;
    try {
      while (gen === this.gen && (!vNext.done || !aNext.done)) {
        const takeVideo = aNext.done || (!vNext.done && vNext.value.timestamp <= aNext.value.timestamp);
        if (takeVideo) {
          const p = vNext.value;
          vNext = await vIt.next();
          if (p.timestamp < start) continue; // leading frames of an open GOP: can't be decoded from here
          await vSrc.add(p.clone({ timestamp: p.timestamp - start }), vFirst ? { decoderConfig: this.vConfig } : undefined);
          vFirst = false;
        } else {
          const p = aNext.value;
          aNext = await aIt.next();
          if (p.timestamp + p.duration <= start) continue;
          await aSrc.add(p.clone({ timestamp: Math.max(0, p.timestamp - start) }), aFirst ? { decoderConfig: this.aConfig } : undefined);
          aFirst = false;
        }
        if (++n % 50 === 0) await this.backpressure(gen);
      }
      if (gen === this.gen) {
        await output.finalize();
        this.enqueue({ kind: "eos" });
        this.log(`pipeline #${gen}: reached end of file`);
      } else {
        await output.cancel().catch(() => {});
      }
    } catch (e) {
      if (gen === this.gen) this.log(`pipeline #${gen} failed:`, e?.message, e?.stack || e); // stale ones: aborted
      await output.cancel().catch(() => {});
    } finally {
      if (this.running === gen) this.running = null;
    }
  }

  async backpressure(gen) {
    for (;;) {
      if (gen !== this.gen) return;
      const ct = this.video.currentTime;
      const b = this.video.buffered;
      const behind = Math.min(30, this.maxAhead / 2); // keep a little to seek back into; memory stays bounded
      if (b.length && b.start(0) < ct - behind - 20 && !this.ops.some((o) => o.kind === "remove")) {
        this.enqueue({ kind: "remove", start: 0, end: ct - behind });
      }
      const ahead = this.bufferedAhead();
      const browserFull = this.ms?.streaming === false && ahead > 10;
      if (this.ops.length < 3 && ahead < this.maxAhead && !browserFull) return;
      await sleep(250);
    }
  }

  destroy() {
    this.gen++;
    clearTimeout(this.stallTimer);
    clearTimeout(this.quotaTimer);
    this.maxAhead = 60;
    this.ops = [];
    this.sb = null;
    try {
      this.input?.dispose();
    } catch {}
    if (this.objectUrl) URL.revokeObjectURL(this.objectUrl);
    this.objectUrl = null;
  }
}
