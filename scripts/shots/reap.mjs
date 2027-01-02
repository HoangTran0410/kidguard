// Headless Chrome (and the sample server) must never outlive the script that started them (2027-01-02: 5 left running on the Mac).
// reap(children, dirs): on a normal end, process.exit, Ctrl+C, SIGTERM or SIGHUP they are SIGKILLed here and the profile dirs
// removed; if this script itself is SIGKILLed, a tiny detached watcher kills them within ~2 s (the profile dir then stays in the temp folder).
import { spawn } from "node:child_process";
import fs from "node:fs";

export function reap(children, dirs = []) {
  const pids = children.map(c => c.pid).filter(Boolean);
  const stop = () => {
    for (const c of children) if (c.exitCode === null && c.signalCode === null) try { c.kill("SIGKILL"); } catch {}
    for (const d of dirs) try { fs.rmSync(d, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 }); } catch {}
  };
  process.on("exit", stop);
  for (const [s, n] of [["SIGINT", 130], ["SIGTERM", 143], ["SIGHUP", 129]]) if (!process.listenerCount(s)) process.on(s, () => process.exit(n));
  // $1 = this script; each child is checked again by parent: once we are gone it is an orphan (ppid 1), a reused pid is not
  if (pids.length) spawn("/bin/sh", ["-c", `me=$1; shift; while kill -0 "$me" 2>/dev/null; do sleep 2; done; for p in "$@"; do [ "$(ps -o ppid= -p "$p" | tr -d ' ')" = 1 ] && kill -9 "$p"; done`, "reap", String(process.pid), ...pids.map(String)],
    { detached: true, stdio: "ignore" }).unref();
}
