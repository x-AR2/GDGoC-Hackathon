import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  buildMissingConfigMessage,
  extractTryCloudflareUrl,
  parseLsofPids,
  parseSsListeningPids,
  parseTunnelArgs,
  parseWindowsNetstatListeningPids,
  readDotEnvMap,
  resolveTunnelPort,
  tailLines,
} from "../scripts/tunnelLauncher.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "../..");

describe("tunnelLauncher helpers and entrypoints", () => {
  it("parses positional and flag CLI arguments and rejects invalid ports", () => {
    assert.deepEqual(parseTunnelArgs([]), { port: null, noPull: false, help: false });
    assert.deepEqual(parseTunnelArgs(["3005"]), { port: 3005, noPull: false, help: false });
    assert.deepEqual(parseTunnelArgs(["--no-pull", "-p", "4100"]), {
      port: 4100,
      noPull: true,
      help: false,
    });
    assert.deepEqual(parseTunnelArgs(["--port=8080", "--help"]), {
      port: 8080,
      noPull: false,
      help: true,
    });

    assert.throws(() => parseTunnelArgs(["0"]), /port/i);
    assert.throws(() => parseTunnelArgs(["70000"]), /port/i);
    assert.throws(() => parseTunnelArgs(["not-a-port"]), /port/i);
    assert.throws(() => parseTunnelArgs(["--bogus"]), /Unknown argument/i);
  });

  it("reads .env port safely without mutating process.env and applies priority order", () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "sakhisafe-tunnel-env-"));
    try {
      const envPath = path.join(tmpDir, ".env");
      fs.writeFileSync(
        envPath,
        "# comment\r\nPORT='3456'\r\nHOST=\"127.0.0.1\"\r\n",
        "utf8"
      );
      const dotEnv = readDotEnvMap(envPath);
      assert.equal(dotEnv.PORT, "3456");
      assert.equal(dotEnv.HOST, "127.0.0.1");

      assert.equal(resolveTunnelPort({ cliPort: 4000, env: { PORT: "3999" }, dotEnv }), 4000);
      assert.equal(resolveTunnelPort({ cliPort: null, env: { PORT: "3999" }, dotEnv }), 3999);
      assert.equal(resolveTunnelPort({ cliPort: null, env: {}, dotEnv }), 3456);
      assert.equal(resolveTunnelPort({ cliPort: null, env: {}, dotEnv: {} }), 3000);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });

  it("extracts trycloudflare.com tunnel URLs while ignoring Cloudflare API URLs", () => {
    const logs = [
      'ERR Post "https://api.trycloudflare.com/tunnel": context deadline exceeded',
      "2026-12-05T09:00:00Z INF +------------------------------------------------------------+",
      "2026-12-05T09:00:00Z INF |  https://Myspace-Prep-Hey-Clubs.trycloudflare.com          |",
    ].join("\n");

    assert.equal(extractTryCloudflareUrl(logs), "https://myspace-prep-hey-clubs.trycloudflare.com");
    assert.equal(
      extractTryCloudflareUrl('Post "https://api.trycloudflare.com/tunnel": timeout'),
      ""
    );
    assert.equal(extractTryCloudflareUrl("no url here"), "");
  });

  it("parses Windows netstat, Linux ss, and lsof listening PIDs accurately", () => {
    const netstat = [
      "  Proto  Local Address          Foreign Address        State           PID",
      "  TCP    0.0.0.0:3000           0.0.0.0:0              LISTENING       4321",
      "  TCP    [::]:3000              [::]:0                 LISTENING       4321",
      "  TCP    127.0.0.1:30001        0.0.0.0:0              LISTENING       9999",
      "  TCP    127.0.0.1:3000         127.0.0.1:51234        ESTABLISHED     8888",
      "  TCP    127.0.0.1:3000         0.0.0.0:0              LISTENING       1111",
    ].join("\r\n");
    assert.deepEqual(parseWindowsNetstatListeningPids(netstat, 3000, 1111), [4321]);

    const ssOut = 'LISTEN 0 511 0.0.0.0:3000 0.0.0.0:* users:(("node",pid=5555,fd=21))';
    assert.deepEqual(parseSsListeningPids(ssOut, 100), [5555]);

    assert.deepEqual(parseLsofPids("2222\n3333\n2222\n", 3333), [2222]);
  });

  it("formats log tails and OS-specific missing config messages", () => {
    assert.equal(tailLines("a\nb\nc\nd\n\n", 2), "c\nd");
    const winMsg = buildMissingConfigMessage({ bridgeDir: "C:\\repo\\bridge", platform: "win32" });
    assert.match(winMsg, /bridge\\\.env\.example/);
    const unixMsg = buildMissingConfigMessage({ bridgeDir: "/repo/bridge", platform: "linux" });
    assert.match(unixMsg, /\.\/setup\.sh/);
  });

  it("ships valid executable tunnel.sh (including via symlink) and CRLF tunnel.bat", () => {
    const shPath = path.join(REPO_ROOT, "tunnel.sh");
    const batPath = path.join(REPO_ROOT, "tunnel.bat");
    assert.equal(fs.existsSync(shPath), true);
    assert.equal(fs.existsSync(batPath), true);

    const batRaw = fs.readFileSync(batPath, "utf8");
    assert.equal(batRaw.includes("\r\n"), true, "tunnel.bat must use CRLF line endings");
    assert.equal(/[^\r]\n/.test(batRaw), false, "tunnel.bat must not contain bare LF line endings");

    const directRes = spawnSync("bash", [shPath, "--help"], { encoding: "utf8" });
    assert.equal(directRes.status, 0);
    assert.match(directRes.stdout, /Usage: tunnel\.sh/);

    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "sakhisafe-tunnel-sym-"));
    try {
      const symlinkPath = path.join(tmpDir, "tunnel");
      fs.symlinkSync(shPath, symlinkPath);
      const symlinkRes = spawnSync(symlinkPath, ["--help"], { encoding: "utf8" });
      assert.equal(symlinkRes.status, 0);
      assert.match(symlinkRes.stdout, /Usage: tunnel\.sh/);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
