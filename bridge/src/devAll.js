import { spawn } from "node:child_process";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const bridgeDir = path.resolve(__dirname, "..");

const serverProc = spawn("node", ["src/index.js"], {
  cwd: bridgeDir,
  stdio: ["inherit", "inherit", "inherit", "ipc"],
});

let exiting = false;
let tunnelProc = null;
let tunnelRestartTimer = null;
let lastSyncedPublicUrl = "";

function startTunnel() {
  if (exiting) return;
  const proc = spawn("bash", ["./tunnel.sh"], {
    cwd: bridgeDir,
    stdio: ["inherit", "pipe", "inherit"],
  });
  tunnelProc = proc;

  let stdoutBuffer = "";
  proc.stdout?.on("data", (chunk) => {
    process.stdout.write(chunk);
    stdoutBuffer = (stdoutBuffer + chunk.toString("utf8")).slice(-4096);
    const match = stdoutBuffer.match(/https:\/\/[a-zA-Z0-9-]+\.trycloudflare\.com/i);
    if (match && match[0] !== lastSyncedPublicUrl) {
      lastSyncedPublicUrl = match[0];
      if (serverProc.connected) {
        serverProc.send?.({ type: "public_url", url: lastSyncedPublicUrl });
      }
    }
  });

  proc.on("error", (err) => {
    if (!exiting) {
      console.error(`Cloudflare tunnel spawn error: ${err?.message || err}`);
    }
  });

  proc.on("exit", (code) => {
    if (tunnelProc === proc) {
      tunnelProc = null;
    }
    if (!exiting) {
      console.error(`Cloudflare tunnel exited with code ${code ?? 1}; restarting in 3000ms...`);
      tunnelRestartTimer = setTimeout(() => {
        tunnelRestartTimer = null;
        startTunnel();
      }, 3000);
    }
  });
}

startTunnel();

function shutdown(code = 0) {
  if (exiting) return;
  exiting = true;
  if (tunnelRestartTimer) {
    clearTimeout(tunnelRestartTimer);
    tunnelRestartTimer = null;
  }
  serverProc.kill("SIGTERM");
  tunnelProc?.kill("SIGTERM");
  setTimeout(() => process.exit(code), 800).unref();
}

serverProc.on("exit", (code) => {
  if (!exiting) {
    console.error(`Bridge server exited with code ${code ?? 1}`);
    shutdown(code ?? 1);
  }
});

process.on("SIGINT", () => shutdown(0));
process.on("SIGTERM", () => shutdown(0));
