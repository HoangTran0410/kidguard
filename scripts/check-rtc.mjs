#!/usr/bin/env node
// ui/assets/rtc.js must not wait for every STUN server before the offer leaves. INCIDENT 2026-12-29: one that never answers
// cost a flat 5 s on each listen / call. A fake RTCPeerConnection finds its addresses but never reports "complete".
import fs from "node:fs";
const src = fs.readFileSync(new URL("../ui/assets/rtc.js", import.meta.url), "utf8");
let cands = [];
globalThis.window = globalThis;
globalThis.RTCPeerConnection = class extends EventTarget {
  iceGatheringState = "gathering"; connectionState = "new"; localDescription = null;
  addTransceiver() {} getSenders() { return []; } createDataChannel() { return {}; } close() {}
  async createOffer() { return { type: "offer", sdp: "v=0\r\n" }; }
  async setLocalDescription(d) {
    this.localDescription = d;
    for (const [ms, typ] of cands) setTimeout(() => this.dispatchEvent(Object.assign(new Event("icecandidate"), { candidate: { candidate: `candidate:1 1 udp 1 1.2.3.4 5 typ ${typ} raddr 0.0.0.0` } })), ms);
  }
};
const RTC = new Function(src + "\nreturn RTC")();
const stun = [{ urls: ["stun:a"] }], turn = [{ urls: ["stun:a", "turn:b"] }];
let bad = 0;
for (const [name, ice, cs, lo, hi] of [
  ["stun: leaves after srflx", stun, [[5, "host"], [50, "srflx"]], 400, 1500],
  ["turn: waits for the relay address", turn, [[5, "host"], [50, "srflx"], [900, "relay"]], 1250, 2500],
  ["no public address: the 5 s cap", stun, [[5, "host"]], 4900, 6000],
]) {
  cands = cs; const t = Date.now(), c = await RTC.open({ listen: true, ice }), ms = Date.now() - t; c.close();
  if (ms < lo || ms > hi) { bad++; console.error(`check-rtc: ${name}: ${ms} ms, want ${lo}-${hi}`); }
}
if (bad) process.exit(1);
console.log("RTC gathering check ok: 3 cases");
process.exit(0);
