#!/usr/bin/env node
// Remote control: a tap on the kid's picture must land where the parent pressed. INCIDENT 2026-12-29: the <img> box is
// wider than the picture (object-fit: contain + max-height), taps were counted from the box. CI + build.sh.
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";

const src = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "../ui/assets/tab-screen.js"), "utf8");
const m = /^scr\.pic = ([\s\S]*?\n\});/m.exec(src);
assert(m, "no scr.pic in tab-screen.js");
const scrPic = vm.runInNewContext("(" + m[1] + ")");
const near = (a, b) => assert(Math.abs(a - b) < .01, `${a} != ${b}`);

// 1080x2400 screen, frame 324x720, in a 328x600 box: picture is 270 wide with 29 px bands
let p = scrPic({ left: 16, top: 100, width: 328, height: 600 }, 324, 720);
near(p.width, 270); near(p.height, 600); near(p.left, 45); near(p.top, 100);
near((p.left + p.width * .95 - p.left) / p.width, .95);
// landscape in the same box: bands above and below
p = scrPic({ left: 0, top: 0, width: 328, height: 600 }, 720, 324);
near(p.width, 328); near(p.height, 147.6); near(p.top, 226.2);
// box fits the picture; no frame yet
p = scrPic({ left: 5, top: 6, width: 162, height: 360 }, 324, 720); near(p.left, 5); near(p.width, 162);
p = scrPic({ left: 5, top: 6, width: 100, height: 50 }, 0, 0); near(p.left, 5); near(p.width, 100);
// the pointer handlers must use it
assert(/pointerdown[^\n]*r: picR\(\)/.test(src), "pointerdown does not map through picR()");
console.log("Tap mapping ok");
