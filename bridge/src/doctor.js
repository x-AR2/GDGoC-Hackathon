import fs from "node:fs";
import net from "node:net";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { getConfiguredAiProviders } from "../../backend/src/config.js";
import { getBridgeConfig, loadBridgeEnv } from "./config.js";
import { parseEncryptionKey } from "./crypto.js";
import { initializeBridgeFirebase } from "./index.js";

function report(status, checkName, detail, fix = "") {
  const tag = status === "PASS" ? "PASS" : "FAIL";
  console.log(`[${tag}] ${checkName}: ${detail}`);
  if (status !== "PASS" && fix) {
    console.log(`       Fix: ${fix}`);
  }
}

function isInsideRepo(filePath, repoRoot) {
  const resolvedFile = path.resolve(filePath);
  const resolvedRepo = path.resolve(repoRoot);
  return resolvedFile === resolvedRepo || resolvedFile.startsWith(`${resolvedRepo}${path.sep}`);
}

function checkPortAvailable(host, port) {
  return new Promise((resolve) => {
    const tester = net.createServer();
    tester.once("error", (err) => {
      resolve({ ok: false, error: err.code || err.message });
    });
    tester.once("listening", () => {
      tester.close(() => resolve({ ok: true }));
    });
    tester.listen(port, host);
  });
}

async function runDoctor() {
  loadBridgeEnv();
  const __dirname = path.dirname(fileURLToPath(import.meta.url));
  const repoRoot = path.resolve(__dirname, "../..");
  const config = getBridgeConfig(process.env);
  let failures = 0;

  // 1. PORT
  if (Number.isInteger(config.port) && config.port >= 1 && config.port <= 65535) {
    report("PASS", "PORT", `Valid port ${config.port}`);
  } else {
    failures++;
    report("FAIL", "PORT", "Invalid port configured", "Set PORT=3000 in bridge/.env");
  }

  // 2. SESSION_ENCRYPTION_KEY
  try {
    const key = parseEncryptionKey(config.sessionEncryptionKeyRaw);
    report("PASS", "SESSION_ENCRYPTION_KEY", `Present (${key.length} bytes)`);
  } catch (err) {
    failures++;
    report(
      "FAIL",
      "SESSION_ENCRYPTION_KEY",
      err.message,
      "Run: openssl rand -hex 32 and set SESSION_ENCRYPTION_KEY=<value> in bridge/.env"
    );
  }

  // 3. AI Provider Keys (OpenRouter / Gemini / Groq / Cerebras / Mistral / Custom)
  const configuredProviders = getConfiguredAiProviders(process.env);
  if (configuredProviders.length > 0) {
    report(
      "PASS",
      "AI_PROVIDERS",
      `${configuredProviders
        .map((p) => {
          const count = (p.apiKeys || (p.apiKey ? [p.apiKey] : [])).length;
          return count > 1 ? `${p.name} (${count} keys)` : p.name;
        })
        .join(" -> ")} configured`
    );
  } else {
    failures++;
    report(
      "FAIL",
      "AI_PROVIDERS",
      "No AI provider key configured",
      "Set OPENROUTER_API_KEY, GEMINI_API_KEY, or GROQ_API_KEY in bridge/.env"
    );
  }

  // 4. FIREBASE_SERVICE_ACCOUNT_PATH / JSON
  let serviceAccountOk = false;
  if (config.firebaseServiceAccountPath) {
    const resolvedSa = path.resolve(config.firebaseServiceAccountPath);
    if (!fs.existsSync(resolvedSa)) {
      failures++;
      report(
        "FAIL",
        "FIREBASE_SERVICE_ACCOUNT_PATH",
        `File does not exist at ${resolvedSa}`,
        "Download Firebase Admin JSON to ~/.config/sakhisafe/service-account.json and update bridge/.env"
      );
    } else if (isInsideRepo(resolvedSa, repoRoot)) {
      failures++;
      report(
        "FAIL",
        "FIREBASE_SERVICE_ACCOUNT_PATH",
        "Service account file must NOT be inside the git repository directory",
        "Move it to ~/.config/sakhisafe/service-account.json outside the repository"
      );
    } else {
      try {
        const parsed = JSON.parse(fs.readFileSync(resolvedSa, "utf8"));
        if (parsed.type === "service_account" && parsed.project_id && parsed.private_key && parsed.client_email) {
          serviceAccountOk = true;
          report("PASS", "FIREBASE_SERVICE_ACCOUNT_PATH", "Valid service account JSON outside repository");
        } else {
          failures++;
          report(
            "FAIL",
            "FIREBASE_SERVICE_ACCOUNT_PATH",
            "JSON is missing required service_account fields",
            "Re-download a Firebase Admin SDK private key JSON from Firebase Console"
          );
        }
      } catch {
        failures++;
        report(
          "FAIL",
          "FIREBASE_SERVICE_ACCOUNT_PATH",
          "File is not valid JSON",
          "Re-download a valid Firebase Admin SDK JSON file"
        );
      }
    }
  } else if (config.firebaseServiceAccountJson) {
    serviceAccountOk = true;
    report("PASS", "FIREBASE_SERVICE_ACCOUNT_JSON", "Present in environment");
  } else {
    failures++;
    report(
      "FAIL",
      "FIREBASE_SERVICE_ACCOUNT_PATH",
      "Not set",
      "Run ./setup.sh or set FIREBASE_SERVICE_ACCOUNT_PATH=~/.config/sakhisafe/service-account.json in bridge/.env"
    );
  }

  // 5. FIRESTORE_DATABASE_ID
  if (config.firestoreDatabaseId) {
    report("PASS", "FIRESTORE_DATABASE_ID", `Configured (${config.firestoreDatabaseId})`);
  } else {
    failures++;
    report("FAIL", "FIRESTORE_DATABASE_ID", "Missing", "Set FIRESTORE_DATABASE_ID in bridge/.env");
  }

  // 6. Port availability
  const portCheck = await checkPortAvailable(config.host, config.port);
  if (portCheck.ok) {
    report("PASS", "PORT_BIND", `Port ${config.port} is free`);
  } else {
    failures++;
    report(
      "FAIL",
      "PORT_BIND",
      `Port ${config.port} is unavailable (${portCheck.error})`,
      `Stop the conflicting process or change PORT in bridge/.env`
    );
  }

  // 7. Live Firebase connectivity
  if (serviceAccountOk) {
    try {
      const { db, projectId } = initializeBridgeFirebase(config);
      await db.collection("bridge_sessions").limit(1).get();
      report("PASS", "FIREBASE_CONNECTIVITY", `Connected to Firestore project ${projectId}`);
    } catch (err) {
      failures++;
      report(
        "FAIL",
        "FIREBASE_CONNECTIVITY",
        err?.message || "Could not connect to Firestore",
        "Verify internet access, Firestore database ID, and service account IAM permissions"
      );
    }
  } else {
    failures++;
    report(
      "FAIL",
      "FIREBASE_CONNECTIVITY",
      "Skipped because Firebase credentials failed validation",
      "Fix FIREBASE_SERVICE_ACCOUNT_PATH first"
    );
  }

  console.log("");
  if (failures === 0) {
    console.log("Doctor summary: ALL CHECKS PASSED. Run `npm start` or `npm run dev:all`.");
    process.exit(0);
  } else {
    console.log(`Doctor summary: ${failures} check(s) failed.`);
    process.exit(1);
  }
}

runDoctor().catch((err) => {
  console.error(`Doctor error: ${err?.message || err}`);
  process.exit(1);
});
