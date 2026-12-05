import { spawn, spawnSync } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_BRIDGE_DIR = path.resolve(__dirname, "..");
const DEFAULT_REPO_DIR = path.resolve(DEFAULT_BRIDGE_DIR, "..");

const TRYCLOUDFLARE_REGEX = /https:\/\/([a-z0-9-]+)\.trycloudflare\.com(?![a-z0-9.-]|\/[^\s|])/gi;

export function parseTunnelArgs(argv = []) {
  const result = {
    port: null,
    noPull: false,
    help: false,
  };

  for (let i = 0; i < argv.length; i++) {
    const arg = String(argv[i] ?? "").trim();
    if (!arg) continue;

    if (arg === "-h" || arg === "--help") {
      result.help = true;
      continue;
    }
    if (arg === "--no-pull") {
      result.noPull = true;
      continue;
    }
    if (arg === "-p" || arg === "--port") {
      const nextVal = argv[++i];
      result.port = validatePortNumber(nextVal, arg);
      continue;
    }
    if (arg.startsWith("--port=")) {
      result.port = validatePortNumber(arg.slice("--port=".length), "--port");
      continue;
    }
    if (!arg.startsWith("-") && result.port === null) {
      result.port = validatePortNumber(arg, "port");
      continue;
    }
    throw new Error(`Unknown argument: ${arg}`);
  }

  return result;
}

export function validatePortNumber(raw, label = "port") {
  const cleaned = String(raw ?? "").trim();
  if (!/^\d+$/.test(cleaned)) {
    throw new Error(`Invalid ${label} "${cleaned || "(empty)"}". Expected a port number between 1 and 65535.`);
  }
  const num = Number.parseInt(cleaned, 10);
  if (!Number.isInteger(num) || num < 1 || num > 65535) {
    throw new Error(`Invalid ${label} "${cleaned}". Expected a port number between 1 and 65535.`);
  }
  return num;
}

export function readDotEnvMap(envFilePath) {
  const values = {};
  if (!envFilePath || !fs.existsSync(envFilePath)) {
    return values;
  }
  const content = fs.readFileSync(envFilePath, "utf8");
  for (const rawLine of content.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const eqIndex = line.indexOf("=");
    if (eqIndex <= 0) continue;
    const key = line.slice(0, eqIndex).trim();
    let value = line.slice(eqIndex + 1).trim();
    if (
      (value.startsWith('"') && value.endsWith('"')) ||
      (value.startsWith("'") && value.endsWith("'"))
    ) {
      value = value.slice(1, -1);
    }
    values[key] = value;
  }
  return values;
}

export function resolveTunnelPort({ cliPort = null, env = process.env, dotEnv = {} } = {}) {
  if (cliPort !== null && cliPort !== undefined) {
    return validatePortNumber(cliPort, "port");
  }
  const envPort = String(env?.PORT ?? "").trim();
  if (envPort) {
    return validatePortNumber(envPort, "PORT");
  }
  const filePort = String(dotEnv?.PORT ?? "").trim();
  if (filePort) {
    return validatePortNumber(filePort, "PORT in bridge/.env");
  }
  return 3000;
}

export function extractTryCloudflareUrl(text) {
  const input = String(text || "");
  TRYCLOUDFLARE_REGEX.lastIndex = 0;
  let match;
  while ((match = TRYCLOUDFLARE_REGEX.exec(input)) !== null) {
    if (match[1].toLowerCase() === "api") continue;
    return match[0].toLowerCase();
  }
  return "";
}

export function parseWindowsNetstatListeningPids(netstatOutput, port, selfPid = process.pid) {
  const targetPort = String(port);
  const pids = new Set();
  for (const rawLine of String(netstatOutput || "").split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || !/^TCP\s+/i.test(line)) continue;
    const parts = line.split(/\s+/);
    if (parts.length < 5) continue;
    const localAddr = parts[1];
    const state = parts[3].toUpperCase();
    const pid = Number.parseInt(parts[4], 10);
    if (state !== "LISTENING") continue;
    if (!Number.isInteger(pid) || pid <= 0 || pid === selfPid) continue;
    const colonIdx = localAddr.lastIndexOf(":");
    if (colonIdx === -1) continue;
    const addrPort = localAddr.slice(colonIdx + 1);
    if (addrPort === targetPort) {
      pids.add(pid);
    }
  }
  return [...pids];
}

export function parseSsListeningPids(ssOutput, selfPid = process.pid) {
  const pids = new Set();
  const regex = /pid=(\d+)/g;
  let match;
  while ((match = regex.exec(String(ssOutput || ""))) !== null) {
    const pid = Number.parseInt(match[1], 10);
    if (Number.isInteger(pid) && pid > 0 && pid !== selfPid) {
      pids.add(pid);
    }
  }
  return [...pids];
}

export function parseLsofPids(lsofOutput, selfPid = process.pid) {
  const pids = new Set();
  for (const rawLine of String(lsofOutput || "").split(/\r?\n/)) {
    const pid = Number.parseInt(rawLine.trim(), 10);
    if (Number.isInteger(pid) && pid > 0 && pid !== selfPid) {
      pids.add(pid);
    }
  }
  return [...pids];
}

export function tailLines(text, maxLines = 20) {
  const lines = String(text || "")
    .replace(/\r\n/g, "\n")
    .split("\n");
  while (lines.length > 0 && lines[lines.length - 1] === "") {
    lines.pop();
  }
  return lines.slice(-maxLines).join("\n");
}

export function buildMissingConfigMessage({ bridgeDir, platform = process.platform } = {}) {
  const envPath = path.join(bridgeDir, ".env");
  if (platform === "win32") {
    return [
      `Missing ${envPath}.`,
      "Copy bridge\\.env.example to bridge\\.env and configure:",
      "  - SESSION_ENCRYPTION_KEY (64-char hex string)",
      "  - At least one AI key (GROQ_API_KEY, OPENROUTER_API_KEY, or GEMINI_API_KEY)",
      "  - FIREBASE_SERVICE_ACCOUNT_PATH (saved outside this repository) and FIREBASE_PROJECT_ID",
    ].join("\n");
  }
  return [
    `Missing ${envPath}.`,
    "Run initial setup first:",
    `  cd "${bridgeDir}" && chmod +x setup.sh && ./setup.sh`,
  ].join("\n");
}

function printHelp() {
  console.log(
    [
      "Usage: tunnel.sh [port] [options]  |  tunnel.bat [port] [options]",
      "",
      "Options:",
      "  -p, --port <port>   Port for the local WhatsApp bridge (default: PORT from bridge/.env or 3000)",
      "      --no-pull       Skip git pull --ff-only before starting",
      "  -h, --help          Show this help message",
    ].join("\n")
  );
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function commandExists(cmd, args = ["--version"]) {
  const res = spawnSync(cmd, args, {
    stdio: "ignore",
    windowsHide: true,
  });
  return !res.error && res.status === 0;
}

function runNpmCommand(args, { cwd, quiet = false } = {}) {
  const spawnOpts = {
    cwd,
    stdio: quiet ? "pipe" : "inherit",
    windowsHide: true,
  };
  if (process.platform === "win32") {
    return spawnSync("cmd.exe", ["/d", "/s", "/c", "npm", ...args], spawnOpts);
  }
  return spawnSync("npm", args, spawnOpts);
}

function isPortAvailable(port, host = "0.0.0.0") {
  return new Promise((resolve) => {
    const server = net.createServer();
    server.once("error", () => resolve(false));
    server.once("listening", () => {
      server.close(() => resolve(true));
    });
    server.listen(port, host);
  });
}

async function waitForPortFree(port, host, timeoutMs = 4000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (await isPortAvailable(port, host)) {
      return true;
    }
    await sleep(250);
  }
  return isPortAvailable(port, host);
}

function findListeningPids(port) {
  if (process.platform === "win32") {
    const res = spawnSync("netstat", ["-ano", "-p", "tcp"], {
      encoding: "utf8",
      windowsHide: true,
    });
    if (res.error) return [];
    return parseWindowsNetstatListeningPids(res.stdout, port);
  }

  const lsofRes = spawnSync("lsof", ["-nP", `-iTCP:${port}`, "-sTCP:LISTEN", "-t"], {
    encoding: "utf8",
  });
  if (!lsofRes.error && lsofRes.stdout) {
    const pids = parseLsofPids(lsofRes.stdout);
    if (pids.length > 0) return pids;
  }

  if (process.platform === "linux") {
    const ssRes = spawnSync("ss", ["-ltnp", `sport = :${port}`], {
      encoding: "utf8",
    });
    if (!ssRes.error && ssRes.stdout) {
      return parseSsListeningPids(ssRes.stdout);
    }
  }

  return [];
}

function terminatePids(pids, force = false) {
  let terminatedAny = false;
  for (const pid of pids) {
    if (process.platform === "win32") {
      const res = spawnSync("taskkill", ["/PID", String(pid), "/T", "/F"], {
        stdio: "ignore",
        windowsHide: true,
      });
      if (!res.error && res.status === 0) {
        terminatedAny = true;
      }
      continue;
    }
    try {
      process.kill(pid, force ? "SIGKILL" : "SIGTERM");
      terminatedAny = true;
    } catch {
      // Process already exited or lacks permissions
    }
  }
  return terminatedAny;
}

async function stopExistingBridgeOnPort(port, bindHost) {
  let stoppedAny = false;
  const pids = findListeningPids(port);
  if (pids.length > 0) {
    stoppedAny = terminatePids(pids, false);
    if (stoppedAny) {
      const freed = await waitForPortFree(port, bindHost, 3000);
      if (!freed && process.platform !== "win32") {
        terminatePids(findListeningPids(port), true);
        await waitForPortFree(port, bindHost, 2000);
      }
    }
  } else if (process.platform === "linux" && !(await isPortAvailable(port, bindHost))) {
    const fuserRes = spawnSync("fuser", ["-k", `${port}/tcp`], { stdio: "ignore" });
    if (!fuserRes.error && fuserRes.status === 0) {
      stoppedAny = true;
      await waitForPortFree(port, bindHost, 3000);
    }
  }

  if (stoppedAny) {
    console.log("Stopped old bridge");
  }

  if (!(await isPortAvailable(port, bindHost))) {
    throw new Error(`Port ${port} is already in use and could not be freed.`);
  }
}

function stopExistingQuickTunnels() {
  if (process.platform === "win32") {
    spawnSync(
      "powershell",
      [
        "-NoProfile",
        "-NonInteractive",
        "-Command",
        "Get-CimInstance Win32_Process -Filter \"Name='cloudflared.exe'\" | Where-Object { $_.CommandLine -like '*--url*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }",
      ],
      { stdio: "ignore", windowsHide: true }
    );
    return;
  }
  spawnSync("pkill", ["-f", "cloudflared tunnel.*--url"], { stdio: "ignore" });
}

function copyToClipboard(text) {
  const candidates =
    process.platform === "win32"
      ? [{ cmd: "clip", args: [] }]
      : process.platform === "darwin"
        ? [{ cmd: "pbcopy", args: [] }]
        : [
            ...(process.env.WAYLAND_DISPLAY ? [{ cmd: "wl-copy", args: [] }] : []),
            { cmd: "xclip", args: ["-selection", "clipboard"] },
            { cmd: "xsel", args: ["--clipboard", "--input"] },
            { cmd: "wl-copy", args: [] },
          ];

  for (const { cmd, args } of candidates) {
    const res = spawnSync(cmd, args, {
      input: text,
      encoding: "utf8",
      stdio: ["pipe", "ignore", "ignore"],
      timeout: 2000,
      windowsHide: true,
    });
    if (!res.error && res.status === 0) {
      return true;
    }
  }
  return false;
}

async function waitForBridgeReady(port, host, bridgeChild, timeoutMs = 20_000) {
  let earlyExitCode = null;
  const onExit = (code) => {
    earlyExitCode = code ?? 1;
  };
  bridgeChild.once("exit", onExit);

  const probeHost = host === "0.0.0.0" || host === "::" || host === "*" || !host ? "127.0.0.1" : host;
  const url = `http://${probeHost}:${port}/health`;
  const deadline = Date.now() + timeoutMs;

  try {
    while (Date.now() < deadline) {
      if (earlyExitCode !== null) {
        return { ok: false, earlyExitCode };
      }
      try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 1500);
        const res = await fetch(url, { signal: controller.signal });
        clearTimeout(timer);
        if (res.ok) {
          return { ok: true, earlyExitCode: null };
        }
      } catch {
        // Server still starting
      }
      await sleep(500);
    }
    return { ok: false, earlyExitCode };
  } finally {
    bridgeChild.off("exit", onExit);
  }
}

function readLogTail(logPath, maxLines = 20) {
  try {
    return tailLines(fs.readFileSync(logPath, "utf8"), maxLines);
  } catch {
    return "";
  }
}

function printCloudflaredMissingError() {
  console.error("ERROR: 'cloudflared' is not installed or not on PATH.");
  if (process.platform === "win32") {
    console.error("Install on Windows with: winget install Cloudflare.cloudflared");
    console.error("Or download from: https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/downloads/");
  } else if (process.platform === "darwin") {
    console.error("Install on macOS with: brew install cloudflared");
  } else {
    console.error("Install on Arch / EndeavourOS: sudo pacman -S cloudflared");
    console.error("Or download from: https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/downloads/");
  }
}

function killChildProcess(child) {
  if (!child || child.exitCode !== null || child.killed) return;
  if (process.platform === "win32" && child.pid) {
    spawnSync("taskkill", ["/PID", String(child.pid), "/T", "/F"], {
      stdio: "ignore",
      windowsHide: true,
    });
    return;
  }
  try {
    child.kill("SIGTERM");
  } catch {
    // Ignore if already exited
  }
}

function waitForTunnelUrl(tunnelChild, tunnelLogStream, timeoutMs = 30_000) {
  return new Promise((resolve) => {
    let buffer = "";
    let settled = false;

    const finish = (outcome) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      tunnelChild.stdout?.off("data", onData);
      tunnelChild.stderr?.off("data", onData);
      tunnelChild.off("exit", onExit);
      tunnelChild.off("error", onError);
      resolve(outcome);
    };

    const onData = (chunk) => {
      tunnelLogStream.write(chunk);
      buffer = (buffer + chunk.toString("utf8")).slice(-8192);
      const url = extractTryCloudflareUrl(buffer);
      if (url) {
        finish({ ok: true, url });
      }
    };

    const onExit = (code) => {
      finish({ ok: false, reason: `exited with code ${code ?? 1}` });
    };

    const onError = (err) => {
      finish({ ok: false, reason: err?.message || "spawn failed" });
    };

    const timer = setTimeout(() => {
      finish({ ok: false, reason: "timed out waiting for tunnel URL" });
    }, timeoutMs);

    tunnelChild.stdout?.on("data", onData);
    tunnelChild.stderr?.on("data", onData);
    tunnelChild.once("exit", onExit);
    tunnelChild.once("error", onError);
  });
}

export async function runTunnelLauncher({
  argv = process.argv.slice(2),
  repoDir = DEFAULT_REPO_DIR,
  bridgeDir = DEFAULT_BRIDGE_DIR,
} = {}) {
  const args = parseTunnelArgs(argv);
  if (args.help) {
    printHelp();
    return 0;
  }

  const nodeMajor = Number.parseInt(process.versions.node.split(".")[0], 10);
  if (!Number.isFinite(nodeMajor) || nodeMajor < 20) {
    console.error(`ERROR: Node.js 20+ is required (found ${process.version}).`);
    return 1;
  }

  if (!fs.existsSync(path.join(bridgeDir, "package.json"))) {
    console.error(`ERROR: Could not find SakhiSafe bridge directory at ${bridgeDir}`);
    return 1;
  }

  if (!commandExists("cloudflared")) {
    printCloudflaredMissingError();
    return 1;
  }

  const hasGitRepo = fs.existsSync(path.join(repoDir, ".git"));
  let pulledUpdates = false;
  if (!args.noPull && hasGitRepo && commandExists("git")) {
    console.log("Pulling latest code...");
    const pullRes = spawnSync("git", ["pull", "--ff-only"], {
      cwd: repoDir,
      stdio: "inherit",
      windowsHide: true,
    });
    if (pullRes.error || pullRes.status !== 0) {
      console.log("git pull failed, continuing with current code");
    } else {
      pulledUpdates = true;
    }
  }

  const nodeModulesDir = path.join(bridgeDir, "node_modules");
  const hasNodeModules = fs.existsSync(nodeModulesDir);
  if (!hasNodeModules || pulledUpdates) {
    if (!hasNodeModules) {
      console.log("Installing bridge dependencies...");
    }
    const npmRes = runNpmCommand(["install", "--no-audit", "--no-fund"], {
      cwd: bridgeDir,
      quiet: hasNodeModules,
    });
    if (npmRes.error || npmRes.status !== 0) {
      if (!hasNodeModules) {
        const detail = npmRes.error?.message || npmRes.stderr?.toString("utf8")?.trim();
        console.error(`ERROR: npm install failed${detail ? `: ${detail}` : "."}`);
        return 1;
      }
      console.warn("npm install failed, continuing with existing node_modules.");
    }
  }

  const envFilePath = path.join(bridgeDir, ".env");
  const dotEnv = readDotEnvMap(envFilePath);
  if (!fs.existsSync(envFilePath) && !String(process.env.SESSION_ENCRYPTION_KEY || "").trim()) {
    console.error(buildMissingConfigMessage({ bridgeDir, platform: process.platform }));
    return 1;
  }

  const port = resolveTunnelPort({ cliPort: args.port, env: process.env, dotEnv });
  const bindHost = String(process.env.HOST || dotEnv.HOST || "0.0.0.0").trim() || "0.0.0.0";

  await stopExistingBridgeOnPort(port, bindHost);

  const bridgeLogPath = path.join(bridgeDir, "bridge.log");
  const bridgeLogFd = fs.openSync(bridgeLogPath, "w");
  console.log("Starting bridge...");
  const bridgeChild = spawn(process.execPath, ["src/index.js"], {
    cwd: bridgeDir,
    env: { ...process.env, PORT: String(port) },
    detached: true,
    windowsHide: true,
    stdio: ["ignore", bridgeLogFd, bridgeLogFd],
  });
  fs.closeSync(bridgeLogFd);

  const ready = await waitForBridgeReady(port, bindHost, bridgeChild, 20_000);
  if (!ready.ok) {
    console.error("Bridge failed to start, last log lines:");
    const tail = readLogTail(bridgeLogPath, 20);
    if (tail) console.error(tail);
    killChildProcess(bridgeChild);
    return 1;
  }

  bridgeChild.unref();
  const tailHint =
    process.platform === "win32"
      ? `logs: ${bridgeLogPath}`
      : `logs: tail -f "${bridgeLogPath}"`;
  console.log(`Bridge is up on port ${port} (${tailHint})`);

  stopExistingQuickTunnels();

  const tunnelLogPath = path.join(bridgeDir, "cloudflared.log");
  const tunnelLogStream = fs.createWriteStream(tunnelLogPath, { flags: "w" });
  const targetHost = bindHost === "0.0.0.0" || bindHost === "::" || bindHost === "*" ? "127.0.0.1" : bindHost;

  const tunnelChild = spawn(
    "cloudflared",
    ["tunnel", "--no-autoupdate", "--url", `http://${targetHost}:${port}`],
    {
      cwd: bridgeDir,
      stdio: ["ignore", "pipe", "pipe"],
      windowsHide: true,
    }
  );

  let stopping = false;
  const handleSignal = () => {
    if (stopping) return;
    stopping = true;
    killChildProcess(tunnelChild);
    tunnelLogStream.end();
    console.log("\nTunnel stopped.");
    process.exit(0);
  };
  process.once("SIGINT", handleSignal);
  process.once("SIGTERM", handleSignal);

  const tunnelOutcome = await waitForTunnelUrl(tunnelChild, tunnelLogStream, 30_000);
  if (!tunnelOutcome.ok) {
    console.error(`No URL found (${tunnelOutcome.reason}), check the log: ${tunnelLogPath}`);
    tunnelLogStream.end();
    const tail = readLogTail(tunnelLogPath, 20);
    if (tail) console.error(tail);
    killChildProcess(tunnelChild);
    return 1;
  }

  // Keep draining tunnel output to log file so stdout/stderr pipes never fill up
  const drainChunk = (chunk) => tunnelLogStream.write(chunk);
  tunnelChild.stdout?.on("data", drainChunk);
  tunnelChild.stderr?.on("data", drainChunk);

  const url = tunnelOutcome.url;
  const urlFilePath = path.join(bridgeDir, "last-url.txt");
  fs.writeFileSync(urlFilePath, `${url}\n`, "utf8");

  const copied = copyToClipboard(url);
  console.log(`Tunnel live: ${url}${copied ? " (copied to clipboard)" : ""}`);

  const publishRes = spawnSync(process.execPath, ["scripts/publishTunnelUrl.js", url], {
    cwd: bridgeDir,
    encoding: "utf8",
    windowsHide: true,
  });
  if (!publishRes.error && publishRes.status === 0) {
    console.log("URL published to Firestore");
  } else {
    const errDetail = (publishRes.stderr || publishRes.stdout || publishRes.error?.message || "").trim();
    console.log(
      `URL publish failed${errDetail ? ` (${errDetail})` : ""}, set it manually in Firestore or Bot Setup`
    );
  }

  console.log("Press Ctrl+C to stop the tunnel (the bridge keeps running).");

  return await new Promise((resolve) => {
    tunnelChild.once("exit", (code) => {
      tunnelLogStream.end();
      if (!stopping) {
        console.error(`Tunnel exited with code ${code ?? 1}.`);
        resolve(code ?? 1);
      } else {
        resolve(0);
      }
    });
  });
}

const isDirectCli =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(fileURLToPath(import.meta.url));

if (isDirectCli) {
  runTunnelLauncher()
    .then((code) => process.exit(code))
    .catch((err) => {
      console.error(`ERROR: ${err?.message || err}`);
      process.exit(1);
    });
}
