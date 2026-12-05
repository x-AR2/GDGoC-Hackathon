/**
 * Filters incoming Baileys messages so the bridge ONLY replies to 1-on-1 customer chats.
 * Ignores groups, broadcasts, status updates, newsletters, seller's own messages, and system messages.
 */
import {
  isIndividualWhatsappJid,
  normalizeCustomerKey,
  normalizePhoneJid,
} from "./phoneUtils.js";

const RECENT_APPEND_WINDOW_MS = 120_000;

function unwrapMessageContent(message, depth = 0) {
  if (!message || typeof message !== "object" || depth > 5) return null;
  if (message.ephemeralMessage?.message) {
    return unwrapMessageContent(message.ephemeralMessage.message, depth + 1);
  }
  if (message.viewOnceMessage?.message) {
    return unwrapMessageContent(message.viewOnceMessage.message, depth + 1);
  }
  if (message.viewOnceMessageV2?.message) {
    return unwrapMessageContent(message.viewOnceMessageV2.message, depth + 1);
  }
  if (message.viewOnceMessageV2Extension?.message) {
    return unwrapMessageContent(message.viewOnceMessageV2Extension.message, depth + 1);
  }
  if (message.documentWithCaptionMessage?.message) {
    return unwrapMessageContent(message.documentWithCaptionMessage.message, depth + 1);
  }
  if (message.editedMessage?.message) {
    return unwrapMessageContent(message.editedMessage.message, depth + 1);
  }
  if (message.botInvokeMessage?.message) {
    return unwrapMessageContent(message.botInvokeMessage.message, depth + 1);
  }
  if (message.associatedChildMessage?.message) {
    return unwrapMessageContent(message.associatedChildMessage.message, depth + 1);
  }
  if (message.protocolMessage?.editedMessage) {
    return unwrapMessageContent(message.protocolMessage.editedMessage, depth + 1);
  }
  return message;
}

function toTimestampMs(rawTs) {
  if (rawTs == null) return 0;
  let num = 0;
  if (typeof rawTs === "number") {
    num = rawTs;
  } else if (typeof rawTs === "object" && typeof rawTs.toNumber === "function") {
    num = rawTs.toNumber();
  } else {
    num = Number(rawTs);
  }
  if (!Number.isFinite(num) || num <= 0) return 0;
  return num < 10_000_000_000 ? num * 1000 : num;
}

export function isIgnoredRemoteJid(remoteJid) {
  return !isIndividualWhatsappJid(remoteJid);
}

export function classifyIncomingMessage(msg, upsertType = "notify", nowMs = Date.now()) {
  if (!msg || typeof msg !== "object") {
    return { action: "ignore", reason: "empty_message" };
  }
  if (upsertType && upsertType !== "notify") {
    const msgTsMs = toTimestampMs(msg.messageTimestamp);
    const isRecentAppend =
      upsertType === "append" &&
      msgTsMs > 0 &&
      nowMs - msgTsMs <= RECENT_APPEND_WINDOW_MS;
    if (!isRecentAppend) {
      return { action: "ignore", reason: "history_sync_or_append" };
    }
  }

  const key = msg.key || {};
  if (key.fromMe === true) {
    return { action: "ignore", reason: "from_me" };
  }

  const remoteJid = String(key.remoteJid || "").trim();
  if (isIgnoredRemoteJid(remoteJid)) {
    return { action: "ignore", reason: "non_individual_jid" };
  }

  if (msg.messageStubType) {
    return { action: "ignore", reason: "stub_event" };
  }

  const content = unwrapMessageContent(msg.message);
  if (!content) {
    return { action: "ignore", reason: "no_content" };
  }

  if (content.protocolMessage || content.reactionMessage || content.pollUpdateMessage) {
    return { action: "ignore", reason: "protocol_or_reaction" };
  }

  const textBody = String(
    content.conversation ||
      content.extendedTextMessage?.text ||
      content.imageMessage?.caption ||
      content.videoMessage?.caption ||
      content.documentMessage?.caption ||
      content.buttonsResponseMessage?.selectedDisplayText ||
      content.listResponseMessage?.title ||
      content.templateButtonReplyMessage?.selectedDisplayText ||
      content.interactiveResponseMessage?.body?.text ||
      ""
  ).trim();

  // Baileys 6.7.24 delivers phone JIDs on key.senderPn (remoteJidAlt/participantAlt/senderLid are undefined).
  const senderPn = normalizePhoneJid(key.senderPn);
  const senderPhoneJid = senderPn || remoteJid;
  const customerKey = normalizeCustomerKey(senderPn || remoteJid);

  const isImageDocument = Boolean(
    content.documentMessage &&
      (/^image\//i.test(String(content.documentMessage.mimetype || "")) ||
        /\.(?:jpe?g|png|webp)$/i.test(String(content.documentMessage.fileName || "")))
  );
  const hasImage = Boolean(content.imageMessage || isImageDocument);
  const imageMimeType = hasImage
    ? String(content.imageMessage?.mimetype || content.documentMessage?.mimetype || "image/jpeg").trim()
    : "";

  if (textBody) {
    return {
      action: "text",
      remoteJid,
      senderPn,
      senderPhoneJid,
      customerKey,
      pushName: String(msg.pushName || "").trim(),
      text: textBody.slice(0, 2000),
      caption: textBody.slice(0, 2000),
      hasImage,
      imageMimeType,
      key,
    };
  }

  const hasMedia = Boolean(
    hasImage ||
      content.imageMessage ||
      content.videoMessage ||
      content.audioMessage ||
      content.documentMessage ||
      content.stickerMessage ||
      content.pttMessage
  );

  if (hasMedia) {
    return {
      action: "media",
      remoteJid,
      senderPn,
      senderPhoneJid,
      customerKey,
      pushName: String(msg.pushName || "").trim(),
      caption: "",
      hasImage,
      imageMimeType,
      key,
    };
  }

  return { action: "ignore", reason: "unsupported_message_type" };
}
