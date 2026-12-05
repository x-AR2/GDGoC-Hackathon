import fs from "node:fs";
import path from "node:path";
import { cert, getApps, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";

export function loadServiceAccountObject(config) {
  if (config.firebaseServiceAccountJson) {
    return JSON.parse(config.firebaseServiceAccountJson);
  }
  if (config.firebaseServiceAccountPath) {
    const resolved = path.resolve(config.firebaseServiceAccountPath);
    if (!fs.existsSync(resolved)) {
      throw new Error(`FIREBASE_SERVICE_ACCOUNT_PATH file not found: ${resolved}`);
    }
    return JSON.parse(fs.readFileSync(resolved, "utf8"));
  }
  throw new Error(
    "Missing Firebase Admin credentials. Set FIREBASE_SERVICE_ACCOUNT_PATH or FIREBASE_SERVICE_ACCOUNT_JSON."
  );
}

export function initializeBridgeFirebase(config) {
  const sa = loadServiceAccountObject(config);
  const projectId = config.firebaseProjectId || sa.project_id || "";
  if (!projectId) {
    throw new Error("Could not determine FIREBASE_PROJECT_ID from env or service account JSON.");
  }

  const app =
    getApps().length > 0
      ? getApps()[0]
      : initializeApp({
          credential: cert(sa),
          projectId,
        });

  const auth = getAuth(app);
  const db = getFirestore(app, config.firestoreDatabaseId);
  const messaging = getMessaging(app);
  return { app, auth, db, messaging, projectId };
}
