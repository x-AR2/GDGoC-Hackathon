import { pathToFileURL } from "node:url";
import { FieldValue } from "firebase-admin/firestore";
import { getBridgeConfig, loadBridgeEnv } from "../src/config.js";
import { initializeBridgeFirebase } from "../src/firebaseAdmin.js";

const TRYCLOUDFLARE_URL_PATTERN = /^https:\/\/[a-z0-9-]+\.trycloudflare\.com$/;

export function validateTunnelUrl(rawUrl) {
  const cleaned = String(rawUrl || "").trim().replace(/\/+$/, "");
  if (!TRYCLOUDFLARE_URL_PATTERN.test(cleaned)) {
    throw new Error(
      `Invalid tunnel URL "${cleaned || "(empty)"}". Expected format: https://<subdomain>.trycloudflare.com`
    );
  }
  return cleaned;
}

export async function publishTunnelUrl(rawUrl, { env = process.env, db = null } = {}) {
  const url = validateTunnelUrl(rawUrl);
  let firestore = db;
  if (!firestore) {
    loadBridgeEnv();
    const config = getBridgeConfig(env);
    const initialized = initializeBridgeFirebase(config);
    firestore = initialized.db;
  }

  await firestore.collection("bridge_config").doc("current").set({
    url,
    updatedAt: FieldValue.serverTimestamp(),
  });
  return url;
}

const isDirectCli =
  process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;

if (isDirectCli) {
  const argUrl = process.argv[2];
  publishTunnelUrl(argUrl)
    .then((publishedUrl) => {
      console.log(`Published bridge tunnel URL to Firestore bridge_config/current: ${publishedUrl}`);
      process.exit(0);
    })
    .catch((err) => {
      console.error(`Failed to publish bridge tunnel URL: ${err?.message || err}`);
      process.exit(1);
    });
}
