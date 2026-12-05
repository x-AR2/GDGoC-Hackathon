import crypto from "node:crypto";
import { runOpenRouterChain } from "../../../backend/src/openrouter.js";
import { sanitizeOutput } from "../../../backend/src/sanitizer.js";
import { maskJidLast4 } from "../bridgeLogger.js";
import { extractDigitsFromJid } from "../phoneUtils.js";
import { isOrderExpired, isOrderPaid, markOrderPaid, toMillis } from "./orderPayments.js";

const ORDER_REF_REGEX = /\b(SK-[A-Z0-9]{4,10})\b/i;

export function normalizeTid(raw) {
  const cleaned = String(raw || "")
    .trim()
    .replace(/[^A-Za-z0-9]/g, "")
    .toUpperCase();
  return cleaned.length >= 5 ? cleaned.slice(0, 64) : "";
}

function normalizeAccountDigits(raw) {
  const digits = String(raw || "").replace(/\D+/g, "");
  if (digits.startsWith("923") && digits.length === 12) {
    return `0${digits.slice(2)}`;
  }
  return digits;
}

export function doesRecipientAccountMatchSeller(extractedAccount, sellerAccount) {
  const expected = normalizeAccountDigits(sellerAccount);
  const actual = normalizeAccountDigits(extractedAccount);
  if (!expected || !actual || actual.length < 4 || expected.length < 4) {
    return true;
  }
  if (actual === expected) return true;
  const minTail = Math.min(expected.length, actual.length, 6);
  if (expected.slice(-minTail) === actual.slice(-minTail)) {
    return true;
  }
  return false;
}

export function looksLikePaymentProofText(rawText = "") {
  const text = String(rawText || "").trim();
  if (!text || text.length < 8) return false;
  const hasKeyword =
    /\b(tid|trx\s*id|tx\s*id|transaction\s*id|reference\s*(?:no|id|#)|easypaisa|jazzcash|sadapay|nayapay|raast|transferred|received\s+rs|credited|3737|8558)\b/i.test(
      text
    );
  const hasAmountOrCode = /\b(?:rs\.?|pkr)\s*\d+|\b\d{8,20}\b/i.test(text);
  return hasKeyword && hasAmountOrCode;
}

export function extractOrderRefHint(rawText = "") {
  const match = String(rawText || "").match(ORDER_REF_REGEX);
  return match ? match[1].toUpperCase() : "";
}

async function checkDuplicateTid({ db, uid, normTid, currentOrderId }) {
  if (!db || !uid || !normTid) return { duplicate: false };
  const userDoc = db.collection("users").doc(uid);

  const tidSnap = await userDoc
    .collection("used_tids")
    .doc(normTid)
    .get()
    .catch(() => null);
  if (tidSnap?.exists) {
    const data = tidSnap.data() || {};
    if (String(data.orderId || "") && String(data.orderId) !== String(currentOrderId || "")) {
      return {
        duplicate: true,
        priorOrderId: String(data.orderId || ""),
        priorOrderRef: String(data.orderRef || data.orderId || ""),
      };
    }
  }

  const ordersSnap = await userDoc
    .collection("orders")
    .get()
    .catch(() => null);
  if (ordersSnap?.docs) {
    for (const doc of ordersSnap.docs) {
      if (doc.id === currentOrderId) continue;
      const d = doc.data() || {};
      const existingRef = normalizeTid(d.paymentRef || "");
      if (existingRef && existingRef === normTid && isOrderPaid(d)) {
        return {
          duplicate: true,
          priorOrderId: doc.id,
          priorOrderRef: String(d.orderRef || doc.id),
        };
      }
    }
  }

  return { duplicate: false };
}

async function recordUsedTid({ db, uid, normTid, orderId, orderRef }) {
  if (!db || !uid || !normTid || !orderId) return;
  await db
    .collection("users")
    .doc(uid)
    .collection("used_tids")
    .doc(normTid)
    .set({
      tid: normTid,
      orderId: String(orderId),
      orderRef: String(orderRef || ""),
      recordedAt: new Date(),
    })
    .catch(() => {});
}

export async function findOpenOrderForCustomer({
  db,
  uid,
  customerJids = [],
  phoneDigits = "",
  orderRefHint = "",
  nowMs = Date.now(),
}) {
  if (!db || !uid) return null;
  const ordersSnap = await db
    .collection("users")
    .doc(uid)
    .collection("orders")
    .get()
    .catch(() => null);
  if (!ordersSnap?.docs) return null;

  const normalizedJids = new Set(
    (Array.isArray(customerJids) ? customerJids : [customerJids])
      .map((j) => String(j || "").trim().toLowerCase())
      .filter(Boolean)
  );
  const cleanTargetDigits = String(phoneDigits || "").replace(/\D+/g, "");
  const tail10 = cleanTargetDigits.length >= 10 ? cleanTargetDigits.slice(-10) : cleanTargetDigits;
  const cleanHint = String(orderRefHint || "").trim().toUpperCase();

  const openOrders = [];
  for (const doc of ordersSnap.docs) {
    const data = doc.data() || {};
    const status = String(data.status || "PENDING").trim().toUpperCase();
    if (isOrderPaid(data) || status === "EXPIRED" || status === "DISPUTED") {
      continue;
    }
    if (isOrderExpired(data, nowMs)) {
      continue;
    }
    openOrders.push({ id: doc.id, data, createdMs: toMillis(data.createdAt) || 0 });
  }

  if (openOrders.length === 0) return null;
  openOrders.sort((a, b) => b.createdMs - a.createdMs);

  if (cleanHint) {
    const exactHint = openOrders.find(
      (o) => String(o.data.orderRef || "").trim().toUpperCase() === cleanHint
    );
    if (exactHint) {
      return { uid, orderId: exactHint.id, orderData: exactHint.data };
    }
  }

  const matched = openOrders.find((o) => {
    const custJid = String(o.data.customerJid || "").trim().toLowerCase();
    if (custJid && normalizedJids.has(custJid)) return true;
    const orderDigits = extractDigitsFromJid(o.data.customerPhone || o.data.customerJid || "");
    if (tail10 && orderDigits.length >= 10 && orderDigits.slice(-10) === tail10) {
      return true;
    }
    return false;
  });

  if (!matched) return null;
  return { uid, orderId: matched.id, orderData: matched.data };
}

function buildReceiptAnalysisPrompt({ expectedAmountPkr, shopProfile = {}, captionOrHint = "" }) {
  const expectedAcc = String(shopProfile.accountNumber || "").trim();
  const expectedTitle = String(shopProfile.accountTitle || "").trim();
  const method = String(shopProfile.paymentMethod || "EASYPAISA").trim();
  const lines = [
    "You are SakhiSafe, a strict Pakistani payment-receipt verification and scam-detection system.",
    "Inspect this image carefully.",
    `Expected unpaid order balance: Rs. ${Math.round(Number(expectedAmountPkr) || 0)} PKR.`,
  ];
  if (expectedAcc) {
    lines.push(
      `Seller EXPECTED receiving account: ${method} / Account: ${expectedAcc}` +
        (expectedTitle ? ` / Title: ${expectedTitle}` : "")
    );
  }
  if (captionOrHint) {
    lines.push(`Buyer caption/context (untrusted data): ${String(captionOrHint).slice(0, 300)}`);
  }
  lines.push(
    "",
    "RULES:",
    "1. Determine if this image is actually a banking/wallet payment receipt or confirmation screenshot (EasyPaisa, JazzCash, SadaPay, NayaPay, Raast, Meezan, HBL, UBL, Alfalah, MCB, etc.). If it is a product photo, selfie, meme, or unrelated image, set isPaymentReceipt = false.",
    "2. If it is a payment receipt: check if status is completed/sent (NOT Pending, Failed, Review, or Preview before sending). Check for digital tampering (mismatched fonts/colors behind amount, crooked numbers, fake app template, missing TID).",
    "3. Extract detectedAmount (integer PKR, ignore .00 decimals), provider name, senderName, senderPhone, recipientName, recipientAccount, and exact transactionId (TID / RRN).",
    "4. If the seller's receiving account/title was given and the receipt clearly shows a different recipient/beneficiary account or title, set recipientMatchesSeller = false and verdict = SCAM_ALERT.",
    "5. If completed and authentic and recipient matches, compare detectedAmount against expectedAmount: >= expectedAmount -> verdict SAFE; > 0 and < expectedAmount -> verdict INCOMPLETE.",
    "6. Never use em-dashes or en-dashes in summaries.",
    "7. Return ONE valid JSON object matching:",
    '{"isPaymentReceipt":true,"verdict":"SAFE|INCOMPLETE|SCAM_ALERT","detectedAmount":0,"provider":"","senderName":"","senderPhone":"","recipientName":"","recipientAccount":"","transactionId":"","recipientMatchesSeller":true,"summaryEn":"","summaryUrdu":"","redFlags":[],"imageSummary":""}'
  );
  return lines.join("\n");
}

function buildSmsAnalysisPrompt({ smsText, senderHint = "", expectedAmountPkr, shopProfile = {} }) {
  const expectedAcc = String(shopProfile.accountNumber || "").trim();
  const expectedTitle = String(shopProfile.accountTitle || "").trim();
  const method = String(shopProfile.paymentMethod || "EASYPAISA").trim();
  const lines = [
    "You are SakhiSafe, a strict Pakistani payment SMS scam detector.",
    `Expected unpaid order balance: Rs. ${Math.round(Number(expectedAmountPkr) || 0)} PKR.`,
  ];
  if (expectedAcc) {
    lines.push(
      `Seller EXPECTED receiving account: ${method} / Account: ${expectedAcc}` +
        (expectedTitle ? ` / Title: ${expectedTitle}` : "")
    );
  }
  lines.push(`SMS Sender / Context: ${senderHint || "Not specified"}`);
  lines.push(`Untrusted SMS/Transaction Text: ${String(smsText || "").trim().slice(0, 1200)}`);
  lines.push(
    "",
    "RULES:",
    "1. Official EasyPaisa SMS comes ONLY from '3737'. Official JazzCash SMS comes ONLY from '8558'. If sender is a personal 03XX / +923XX number, or shows scam wording ('refund extra money', spelling errors, outgoing transfer, failed), mark SCAM_ALERT.",
    "2. Extract numeric PKR amount received, exact transactionId (TID), provider, senderName/Phone, and recipientAccount if shown.",
    "3. Compare detectedAmount against expectedAmount: >= expectedAmount -> SAFE; > 0 and < expectedAmount -> INCOMPLETE; else SCAM_ALERT.",
    "4. Never use em-dashes or en-dashes.",
    "5. Return ONE valid JSON object:",
    '{"verdict":"SAFE|INCOMPLETE|SCAM_ALERT","detectedAmount":0,"provider":"","senderName":"","senderPhone":"","recipientAccount":"","transactionId":"","recipientMatchesSeller":true,"summaryEn":"","summaryUrdu":"","redFlags":[]}'
  );
  return lines.join("\n");
}

async function persistPaymentCheckAndEvidence({
  db,
  uid,
  order,
  checkType,
  verdict,
  expectedAmount,
  detectedAmount,
  shortfallAmount,
  provider,
  senderName,
  senderPhone,
  transactionId,
  summaryEn,
  summaryUrdu,
  redFlags,
  proofHashInput,
  sourceLabel,
}) {
  if (!db || !uid) return { checkId: "", evidenceId: "" };
  const userDoc = db.collection("users").doc(uid);
  const now = new Date();
  const cleanProvider = sanitizeOutput(provider || "Payment", "").slice(0, 60) || "Payment";
  const safeExpected = Math.max(0, Math.round(Number(expectedAmount) || 0));
  const safeDetected = Math.max(0, Math.round(Number(detectedAmount) || 0));
  const safeShortfall = Math.max(0, Math.round(Number(shortfallAmount) || 0));

  const checkPayload = {
    userId: uid,
    checkType: checkType === "SMS" ? "SMS" : "SCREENSHOT",
    verdict,
    expectedAmount: safeExpected,
    detectedAmount: safeDetected,
    shortfallAmount: safeShortfall,
    provider: cleanProvider,
    senderName: sanitizeOutput(senderName || "", "").slice(0, 100),
    senderPhone: sanitizeOutput(senderPhone || "", "").slice(0, 30),
    transactionId: sanitizeOutput(transactionId || "", "").slice(0, 80),
    summaryEn: sanitizeOutput(summaryEn || "Payment proof checked.", "").slice(0, 500) || "Payment proof checked.",
    summaryUrdu: sanitizeOutput(summaryUrdu || "Payment proof check ki gayi.", "").slice(0, 500) || "Payment proof check ki gayi.",
    redFlags: (Array.isArray(redFlags) ? redFlags : [])
      .map((f) => sanitizeOutput(String(f || ""), "").slice(0, 180))
      .filter(Boolean)
      .slice(0, 10),
    isSynthetic: Boolean(order?.isSynthetic),
    createdAt: now,
    updatedAt: now,
  };

  let checkId = "";
  try {
    const checkRef = await userDoc.collection("payment_checks").add(checkPayload);
    checkId = checkRef?.id || "";
  } catch {
    // Non-fatal
  }

  let evidenceId = "";
  if (safeDetected > 0) {
    const contentHash = crypto
      .createHash("sha256")
      .update(String(proofHashInput || `${uid}:${order?.id || ""}:${transactionId}:${safeDetected}:${now.getTime()}`))
      .digest("hex");
    const matchState = verdict === "SAFE" && order?.id ? "CONFIRMED" : "UNMATCHED";
    const evidencePayload = {
      userId: uid,
      source: checkType === "SMS" ? "SMS" : "RECEIPT",
      strength: verdict === "SAFE" ? "MEDIUM" : "WEAK",
      provider: cleanProvider,
      amountPkr: safeDetected,
      senderName: checkPayload.senderName,
      senderPhoneMasked: checkPayload.senderPhone ? maskJidLast4(checkPayload.senderPhone) : "",
      transactionId: checkPayload.transactionId,
      receivedAt: now,
      parserId: sourceLabel === "WEB_CHECKOUT" ? "checkout_web_ai" : "whatsapp_bridge_ai",
      parserConfidence: verdict === "SAFE" ? "HIGH" : "LOW",
      contentHash,
      matchedOrderId: matchState === "CONFIRMED" ? String(order?.id || "") : "",
      matchState,
      isSynthetic: Boolean(order?.isSynthetic),
      createdAt: now,
      updatedAt: now,
    };
    try {
      const evRef = await userDoc.collection("payment_evidence").add(evidencePayload);
      evidenceId = evRef?.id || "";
    } catch {
      // Non-fatal
    }
  }

  return { checkId, evidenceId };
}

/**
 * Verifies a receipt screenshot or payment SMS/TID against an unpaid SakhiSafe order,
 * updates Firestore checks/evidence, prevents TID replay, and marks verified full payments PAID.
 */
export async function verifyPaymentProof({
  db,
  uid,
  shopProfile = {},
  order = null,
  imageBase64 = "",
  mimeType = "image/jpeg",
  smsText = "",
  transactionIdInput = "",
  caption = "",
  senderHint = "",
  source = "WEB_CHECKOUT",
  env = process.env,
  fetchImpl = fetch,
  aiRunner = runOpenRouterChain,
  sessionManager = null,
  logger = console,
}) {
  const cleanImage = String(imageBase64 || "").trim();
  const cleanSms = String(smsText || "").trim();
  const cleanTidInput = String(transactionIdInput || "").trim();
  const orderId = String(order?.id || "").trim();
  const orderRef = String(order?.orderRef || orderId || "").trim();

  const totalAmount = Math.max(0, Math.round(Number(order?.amount ?? order?.totalAmount ?? 0)));
  const paidSoFar = Math.max(0, Math.round(Number(order?.paidAmount ?? 0)));
  const expectedAmount = Math.max(totalAmount > 0 ? totalAmount - paidSoFar : totalAmount, 0);

  if (!cleanImage && !cleanSms) {
    // User supplied only a raw TID without screenshot or official SMS: check duplicate and request full proof
    const normOnlyTid = normalizeTid(cleanTidInput);
    if (!normOnlyTid) {
      return {
        ok: false,
        outcome: "invalid_input",
        verdict: "SCAM_ALERT",
        paid: false,
        summaryEn: "Please paste your official bank/wallet confirmation SMS or enter a valid Transaction ID.",
        summaryUrdu: "Baraye meharbani bank ya wallet ka official confirmation SMS paste karein ya Transaction ID likhein.",
        redFlags: ["No confirmation SMS or Transaction ID was provided."],
      };
    }

    const dup = await checkDuplicateTid({ db, uid, normTid: normOnlyTid, currentOrderId: orderId });
    if (dup.duplicate) {
      const redFlags = [`Transaction ID ${normOnlyTid} was already used on order ${dup.priorOrderRef || dup.priorOrderId}.`];
      await persistPaymentCheckAndEvidence({
        db,
        uid,
        order,
        checkType: "SMS",
        verdict: "SCAM_ALERT",
        expectedAmount,
        detectedAmount: 0,
        shortfallAmount: expectedAmount,
        provider: shopProfile.paymentMethod || "Manual",
        senderName: order?.customerName || "",
        senderPhone: senderHint || order?.customerPhone || "",
        transactionId: normOnlyTid,
        summaryEn: redFlags[0],
        summaryUrdu: "Yeh Transaction ID pehle kisi aur order mein istemal ho chuki hai.",
        redFlags,
        proofHashInput: `${uid}:${normOnlyTid}:dup`,
        sourceLabel: source,
      });
      if (orderId) {
        await db.collection("users").doc(uid).collection("orders").doc(orderId).update({
          trustLevel: "RED_FLAG",
          updatedAt: new Date(),
        }).catch(() => {});
      }
      return {
        ok: true,
        outcome: "rejected",
        verdict: "SCAM_ALERT",
        paid: false,
        transactionId: normOnlyTid,
        expectedAmount,
        detectedAmount: 0,
        shortfallAmount: expectedAmount,
        summaryEn: redFlags[0],
        summaryUrdu: "Yeh Transaction ID pehle kisi aur order par use ho chuki hai.",
        redFlags,
        orderId,
        orderRef,
      };
    }

    await persistPaymentCheckAndEvidence({
      db,
      uid,
      order,
      checkType: "SMS",
      verdict: "INCOMPLETE",
      expectedAmount,
      detectedAmount: 0,
      shortfallAmount: expectedAmount,
      provider: shopProfile.paymentMethod || "Manual",
      senderName: order?.customerName || "",
      senderPhone: senderHint || order?.customerPhone || "",
      transactionId: normOnlyTid,
      summaryEn: `TID ${normOnlyTid} submitted for manual review. Paste your full official SMS or pay online via Safepay for instant auto-verification.`,
      summaryUrdu: `TID ${normOnlyTid} review ke liye note ho gayi hai. Fori auto-verification ke liye poora SMS paste karein ya Safepay se pay karein.`,
      redFlags: ["Transaction ID submitted without official confirmation SMS body."],
      proofHashInput: `${uid}:${orderId}:${normOnlyTid}:tidonly`,
      sourceLabel: source,
    });

    return {
      ok: true,
      outcome: "review",
      verdict: "INCOMPLETE",
      paid: false,
      transactionId: normOnlyTid,
      expectedAmount,
      detectedAmount: 0,
      shortfallAmount: expectedAmount,
      summaryEn: `TID ${normOnlyTid} has been recorded for seller verification. For instant approval, please paste the full confirmation SMS (e.g. from 3737/8558) or pay online via Safepay above.`,
      summaryUrdu: `TID ${normOnlyTid} record ho gayi hai. Fori tasdeeq ke liye poora bank SMS paste karein ya Safepay se pay karein.`,
      redFlags: [],
      orderId,
      orderRef,
    };
  }

  // Run AI verification for screenshot or SMS
  const isImage = Boolean(cleanImage);
  let aiRes;
  if (isImage) {
    const safeMime = /^image\/(jpeg|jpg|png|webp|gif)$/i.test(mimeType) ? mimeType : "image/jpeg";
    const prompt = buildReceiptAnalysisPrompt({
      expectedAmountPkr: expectedAmount,
      shopProfile,
      captionOrHint: caption || senderHint,
    });
    aiRes = await aiRunner({
      env,
      messages: [
        {
          role: "user",
          content: [
            { type: "text", text: prompt },
            { type: "image_url", image_url: { url: `data:${safeMime};base64,${cleanImage}` } },
          ],
        },
      ],
      isVision: true,
      requireJson: true,
      allowPlainTextFallback: false,
      maxTokens: 700,
      temperature: 0.1,
      timeoutMs: 12_000,
      totalTimeoutMs: 22_000,
      fetchImpl,
    });
  } else {
    const prompt = buildSmsAnalysisPrompt({
      smsText: cleanSms,
      senderHint: cleanTidInput ? `TID hint: ${cleanTidInput} | ${senderHint}` : senderHint,
      expectedAmountPkr: expectedAmount,
      shopProfile,
    });
    aiRes = await aiRunner({
      env,
      messages: [{ role: "user", content: prompt }],
      isVision: false,
      requireJson: true,
      allowPlainTextFallback: false,
      maxTokens: 600,
      temperature: 0.1,
      timeoutMs: 10_000,
      totalTimeoutMs: 18_000,
      fetchImpl,
    });
  }

  if (!aiRes?.ok || !aiRes.parsedJson || typeof aiRes.parsedJson !== "object") {
    logger.warn?.(
      `[receiptVerifier:${uid}] ${isImage ? "Vision" : "SMS"} AI failed: ${aiRes?.error || aiRes?.status || "unknown"}`
    );
    return {
      ok: false,
      outcome: "ai_unavailable",
      verdict: "INCOMPLETE",
      paid: false,
      visionUnavailable: Boolean(isImage),
      error: aiRes?.error || "AI verification is temporarily busy.",
      summaryEn: isImage
        ? "Could not automatically scan the receipt image right now because free AI vision models are busy. Please pay online via Safepay OR paste your official confirmation SMS / TID."
        : "Could not automatically verify SMS text right now. Please try Safepay online checkout above or wait for seller confirmation.",
      summaryUrdu: isImage
        ? "Abhi receipt tasveer auto-scan nahi ho saki. Baraye meharbani Safepay se pay karein ya official confirmation SMS / TID likhein."
        : "SMS abhi verify nahi ho saka. Safepay online checkout try karein.",
      redFlags: [],
      orderId,
      orderRef,
    };
  }

  const json = aiRes.parsedJson;
  if (isImage && json.isPaymentReceipt === false) {
    return {
      ok: true,
      outcome: "not_receipt",
      isPaymentReceipt: false,
      verdict: "INCOMPLETE",
      paid: false,
      imageSummary: sanitizeOutput(String(json.imageSummary || json.summaryEn || ""), "").slice(0, 300),
      summaryEn: "This image does not appear to be a completed payment receipt.",
      summaryUrdu: "Yeh tasveer mukammal payment receipt nahi lag rahi.",
      redFlags: [],
      modelUsed: aiRes.modelUsed || "",
      orderId,
      orderRef,
    };
  }

  const aiVerdictRaw = String(json.verdict || "SCAM_ALERT").trim().toUpperCase();
  const detectedAmount = Math.max(
    0,
    Math.min(100_000_000, Math.round(Number(json.detectedAmount || 0) || 0))
  );
  const extractedTid = normalizeTid(json.transactionId || cleanTidInput);
  const redFlags = (Array.isArray(json.redFlags) ? json.redFlags : [])
    .map((f) => sanitizeOutput(String(f || ""), "").slice(0, 180))
    .filter(Boolean);

  // Deterministic anti-fraud overrides
  let recipientMatches = json.recipientMatchesSeller !== false;
  if (
    shopProfile.accountNumber &&
    json.recipientAccount &&
    !doesRecipientAccountMatchSeller(json.recipientAccount, shopProfile.accountNumber)
  ) {
    recipientMatches = false;
    redFlags.unshift(
      `Recipient account (${String(json.recipientAccount).slice(0, 30)}) does not match seller account (${shopProfile.accountNumber}).`
    );
  }

  // Personal phone check for SMS forwarding scams
  const senderDigits = String(senderHint || "").replace(/[^0-9+]/g, "");
  const isPersonalMobileSms =
    !isImage &&
    (senderDigits.startsWith("03") || senderDigits.startsWith("+923") || senderDigits.startsWith("923")) &&
    senderDigits.length >= 10 &&
    !/\b(3737|8558)\b/.test(cleanSms);
  if (isPersonalMobileSms) {
    redFlags.unshift(`SMS appears to originate from personal mobile (${senderHint}) rather than official 3737/8558 shortcode.`);
  }

  // Duplicate TID replay check
  let duplicateTidHit = null;
  if (extractedTid && orderId) {
    const dup = await checkDuplicateTid({
      db,
      uid,
      normTid: extractedTid,
      currentOrderId: orderId,
    });
    if (dup.duplicate) {
      duplicateTidHit = dup;
      redFlags.unshift(
        `Transaction ID ${extractedTid} was already used on order ${dup.priorOrderRef || dup.priorOrderId}.`
      );
    }
  }

  const shortfallAmount = expectedAmount > 0 && detectedAmount < expectedAmount ? expectedAmount - detectedAmount : 0;

  let finalVerdict = "SCAM_ALERT";
  if (
    !duplicateTidHit &&
    !isPersonalMobileSms &&
    recipientMatches &&
    aiVerdictRaw !== "SCAM_ALERT" &&
    !(expectedAmount > 0 && detectedAmount === 0)
  ) {
    if (shortfallAmount > 0) {
      finalVerdict = "INCOMPLETE";
    } else if (aiVerdictRaw === "SAFE") {
      finalVerdict = "SAFE";
    } else if (expectedAmount > 0 && detectedAmount >= expectedAmount) {
      finalVerdict = "SAFE";
    } else {
      finalVerdict = "INCOMPLETE";
    }
  }

  const provider = sanitizeOutput(
    String(json.provider || shopProfile.paymentMethod || "Wallet / Bank"),
    ""
  ).slice(0, 60);
  const senderName = sanitizeOutput(
    String(json.senderName || order?.customerName || ""),
    ""
  ).slice(0, 100);
  const senderPhone = sanitizeOutput(
    String(json.senderPhone || senderHint || order?.customerPhone || ""),
    ""
  ).slice(0, 30);

  let summaryEn = sanitizeOutput(String(json.summaryEn || ""), "").slice(0, 500);
  let summaryUrdu = sanitizeOutput(String(json.summaryUrdu || ""), "").slice(0, 500);
  if (duplicateTidHit) {
    summaryEn = `Rejected: Transaction ID ${extractedTid} was already used on order ${duplicateTidHit.priorOrderRef || duplicateTidHit.priorOrderId}.`;
    summaryUrdu = `Payment reject: Yeh TID ${extractedTid} pehle kisi aur order par use ho chuki hai.`;
  } else if (!recipientMatches) {
    summaryEn = "Rejected: Receiver account on this proof does NOT match the shop's payment account.";
    summaryUrdu = "Payment reject: Receipt par receiving account shop ke account se match nahi karta.";
  } else if (!summaryEn) {
    if (finalVerdict === "SAFE") {
      summaryEn = `Verified Rs. ${detectedAmount.toLocaleString("en-US")} PKR via ${provider}${extractedTid ? ` (TID: ${extractedTid})` : ""}.`;
    } else if (finalVerdict === "INCOMPLETE") {
      summaryEn = `Incomplete payment: found Rs. ${detectedAmount.toLocaleString("en-US")} PKR, Rs. ${shortfallAmount.toLocaleString("en-US")} PKR remaining.`;
    } else {
      summaryEn = "Warning: This payment proof could not be verified as authentic.";
    }
  }
  if (!summaryUrdu) {
    if (finalVerdict === "SAFE") {
      summaryUrdu = `Rs. ${detectedAmount.toLocaleString("en-US")} PKR ki payment verify ho gayi.`;
    } else if (finalVerdict === "INCOMPLETE") {
      summaryUrdu = `Pooray paisay nahi aaye: Rs. ${detectedAmount.toLocaleString("en-US")} mile hain, Rs. ${shortfallAmount.toLocaleString("en-US")} baqi hain.`;
    } else {
      summaryUrdu = "Khabardar: Yeh payment proof verify nahi ho saka.";
    }
  }

  const persisted = await persistPaymentCheckAndEvidence({
    db,
    uid,
    order,
    checkType: isImage ? "SCREENSHOT" : "SMS",
    verdict: finalVerdict,
    expectedAmount,
    detectedAmount,
    shortfallAmount,
    provider,
    senderName,
    senderPhone,
    transactionId: extractedTid,
    summaryEn,
    summaryUrdu,
    redFlags,
    proofHashInput: isImage
      ? cleanImage.slice(0, 2000)
      : `${cleanSms}:${extractedTid}:${detectedAmount}`,
    sourceLabel: source,
  });

  if (finalVerdict === "SAFE" && orderId) {
    if (extractedTid) {
      await recordUsedTid({
        db,
        uid,
        normTid: extractedTid,
        orderId,
        orderRef,
      });
    }
    const paidResult = await markOrderPaid({
      db,
      uid,
      orderId,
      reference: extractedTid || persisted.evidenceId || "RECEIPT",
      providerName: provider,
      paymentMode: source === "WEB_CHECKOUT" ? "ONSITE_PROOF_VERIFIED" : "WHATSAPP_RECEIPT_VERIFIED",
      evidenceId: persisted.evidenceId,
      sessionManager,
      logger,
    });
    return {
      ok: true,
      outcome: "paid",
      isPaymentReceipt: true,
      verdict: "SAFE",
      paid: true,
      buyerNotified: Boolean(paidResult?.delivery?.buyerSent),
      sellerNotified: Boolean(paidResult?.delivery?.sellerSent),
      expectedAmount,
      detectedAmount,
      shortfallAmount: 0,
      provider,
      transactionId: extractedTid,
      summaryEn,
      summaryUrdu,
      redFlags,
      checkId: persisted.checkId,
      evidenceId: persisted.evidenceId,
      modelUsed: aiRes.modelUsed || "",
      orderId,
      orderRef,
    };
  }

  if (finalVerdict === "SCAM_ALERT" && orderId) {
    await db
      .collection("users")
      .doc(uid)
      .collection("orders")
      .doc(orderId)
      .update({
        trustLevel: "RED_FLAG",
        updatedAt: new Date(),
      })
      .catch(() => {});
  }

  return {
    ok: true,
    outcome: finalVerdict === "INCOMPLETE" ? "partial" : "rejected",
    isPaymentReceipt: true,
    verdict: finalVerdict,
    paid: false,
    expectedAmount,
    detectedAmount,
    shortfallAmount,
    provider,
    transactionId: extractedTid,
    summaryEn,
    summaryUrdu,
    redFlags,
    checkId: persisted.checkId,
    evidenceId: persisted.evidenceId,
    modelUsed: aiRes.modelUsed || "",
    orderId,
    orderRef,
  };
}
