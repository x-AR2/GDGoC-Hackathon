/**
 * Zero-dependency Firestore REST API client for Cloudflare Workers.
 * Uses Web Crypto API (RS256) with FIREBASE_SERVICE_ACCOUNT_JSON to mint short-lived
 * Google OAuth2 access tokens and read/write the named SakhiSafe Firestore database.
 */

let cachedAccessToken = null;
let cachedTokenExpiryMs = 0;

function base64UrlEncodeBytes(bytes) {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function base64UrlEncodeJson(obj) {
  return base64UrlEncodeBytes(new TextEncoder().encode(JSON.stringify(obj)));
}

function pemToArrayBuffer(pem) {
  const stripped = String(pem || "")
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(stripped);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes.buffer;
}

async function getGoogleAccessToken(env, fetchFn = fetch) {
  const now = Date.now();
  if (cachedAccessToken && now < cachedTokenExpiryMs - 60_000) {
    return cachedAccessToken;
  }

  const rawSa = (env.FIREBASE_SERVICE_ACCOUNT_JSON || "").trim();
  if (!rawSa) {
    throw new Error("FIREBASE_SERVICE_ACCOUNT_JSON secret is not configured on Worker.");
  }

  const sa = JSON.parse(rawSa);
  const iat = Math.floor(now / 1000);
  const exp = iat + 3600;

  const header = base64UrlEncodeJson({ alg: "RS256", typ: "JWT" });
  const claimSet = base64UrlEncodeJson({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/datastore",
    aud: sa.token_uri || "https://oauth2.googleapis.com/token",
    iat,
    exp,
  });

  const unsignedJwt = `${header}.${claimSet}`;
  const privateKey = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );

  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    new TextEncoder().encode(unsignedJwt)
  );
  const assertion = `${unsignedJwt}.${base64UrlEncodeBytes(new Uint8Array(signature))}`;

  const tokenRes = await fetchFn(sa.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });

  if (!tokenRes.ok) {
    const errText = await tokenRes.text().catch(() => "");
    throw new Error(`Google OAuth token exchange failed (${tokenRes.status}): ${errText.slice(0, 200)}`);
  }

  const tokenJson = await tokenRes.json();
  cachedAccessToken = tokenJson.access_token;
  cachedTokenExpiryMs = now + (Number(tokenJson.expires_in) || 3600) * 1000;
  return cachedAccessToken;
}

function firestoreBaseUrl(env) {
  const projectId = (env.FIREBASE_PROJECT_ID || "").trim();
  const dbId = (env.FIRESTORE_DATABASE_ID || "(default)").trim();
  if (!projectId) throw new Error("FIREBASE_PROJECT_ID is not configured.");
  return `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/${encodeURIComponent(dbId)}/documents`;
}

export function decodeFirestoreValue(val) {
  if (!val || typeof val !== "object") return null;
  if ("stringValue" in val) return val.stringValue;
  if ("integerValue" in val) return parseInt(val.integerValue, 10);
  if ("doubleValue" in val) return Number(val.doubleValue);
  if ("booleanValue" in val) return Boolean(val.booleanValue);
  if ("timestampValue" in val) return val.timestampValue;
  if ("nullValue" in val) return null;
  if ("arrayValue" in val) {
    return (val.arrayValue.values || []).map(decodeFirestoreValue);
  }
  if ("mapValue" in val) {
    return decodeFirestoreFields(val.mapValue.fields || {});
  }
  return null;
}

export function decodeFirestoreFields(fields = {}) {
  const obj = {};
  for (const [k, v] of Object.entries(fields)) {
    obj[k] = decodeFirestoreValue(v);
  }
  return obj;
}

export function encodeFirestoreValue(value) {
  if (value === null || value === undefined) return { nullValue: null };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") {
    return Number.isInteger(value)
      ? { integerValue: String(value) }
      : { doubleValue: value };
  }
  if (value instanceof Date) return { timestampValue: value.toISOString() };
  if (typeof value === "string") return { stringValue: value };
  if (Array.isArray(value)) {
    return { arrayValue: { values: value.map(encodeFirestoreValue) } };
  }
  if (typeof value === "object") {
    return { mapValue: { fields: encodeFirestoreFields(value) } };
  }
  return { stringValue: String(value) };
}

export function encodeFirestoreFields(obj) {
  const fields = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined) fields[k] = encodeFirestoreValue(v);
  }
  return fields;
}

export function createFirestoreClient(env, fetchFn = fetch) {
  async function authedFetch(path, options = {}) {
    const token = await getGoogleAccessToken(env, fetchFn);
    const url = `${firestoreBaseUrl(env)}/${path}`;
    const res = await fetchFn(url, {
      ...options,
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
        ...(options.headers || {}),
      },
    });
    return res;
  }

  return {
    async loadShopProfile(uid) {
      const res = await authedFetch(`users/${encodeURIComponent(uid)}/shop_profile/config`);
      if (res.status === 404) return null;
      if (!res.ok) {
        const body = await res.text().catch(() => "");
        throw new Error(`Firestore loadShopProfile HTTP ${res.status}: ${body.slice(0, 180)}`);
      }
      const doc = await res.json();
      return decodeFirestoreFields(doc.fields || {});
    },

    async loadCatalogue(uid) {
      const res = await authedFetch(`users/${encodeURIComponent(uid)}/catalogue?pageSize=100`);
      if (res.status === 404) return [];
      if (!res.ok) {
        const body = await res.text().catch(() => "");
        throw new Error(`Firestore loadCatalogue HTTP ${res.status}: ${body.slice(0, 180)}`);
      }
      const data = await res.json();
      return (data.documents || []).map((doc) => ({
        id: doc.name.split("/").pop(),
        ...decodeFirestoreFields(doc.fields || {}),
      }));
    },

    async createConfirmedOrder(uid, order) {
      const now = new Date();
      const payload = {
        fields: encodeFirestoreFields({
          userId: uid,
          customerName: String(order.customerName || "WhatsApp Customer").slice(0, 100),
          customerPhone: String(order.customerPhone || "").slice(0, 30),
          itemNote: String(order.itemNote || "").slice(0, 200),
          orderRef: String(order.orderRef || "").slice(0, 30),
          source: "WHATSAPP_BOT",
          paymentLink: String(order.paymentLink || "").slice(0, 300),
          verified: false,
          totalAmount: Math.max(1, Math.min(100_000_000, Math.round(order.totalAmount || 1))),
          paidAmount: 0,
          status: "PENDING",
          createdAt: now,
          updatedAt: now,
        }),
      };
      const res = await authedFetch(`users/${encodeURIComponent(uid)}/orders`, {
        method: "POST",
        body: JSON.stringify(payload),
      });
      if (!res.ok) {
        const body = await res.text().catch(() => "");
        throw new Error(`Firestore createConfirmedOrder HTTP ${res.status}: ${body.slice(0, 180)}`);
      }
      const created = await res.json();
      return created.name ? created.name.split("/").pop() : "";
    },

    async updateShopProfileCloudFields(uid, patch) {
      const fieldsWithTs = { ...patch, updatedAt: new Date() };
      const params = Object.keys(fieldsWithTs)
        .map((k) => `updateMask.fieldPaths=${encodeURIComponent(k)}`)
        .join("&");
      const res = await authedFetch(
        `users/${encodeURIComponent(uid)}/shop_profile/config?${params}`,
        {
          method: "PATCH",
          body: JSON.stringify({ fields: encodeFirestoreFields(fieldsWithTs) }),
        }
      );
      if (!res.ok) {
        const body = await res.text().catch(() => "");
        throw new Error(`Firestore updateShopProfileCloudFields HTTP ${res.status}: ${body.slice(0, 180)}`);
      }
    },
  };
}
