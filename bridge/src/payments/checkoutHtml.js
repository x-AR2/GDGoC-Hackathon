import { formatPaymentMethodDisplay } from "../../../backend/src/orderReconciler.js";

export const DEFAULT_URDU_RIBBON_TEXT = "ادائیگی آسان، بھروسہ پکا";
export const DEFAULT_URDU_SHOP_WORD = "دکان";

export function escapeHtml(raw) {
  return String(raw ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function sanitizeHref(href) {
  if (typeof href !== "string") return "";
  const trimmed = href.trim();
  if (/^https?:\/\//i.test(trimmed)) return trimmed;
  if (/^\/pay\/[A-Za-z0-9/_-]+(\?.*)?$/i.test(trimmed)) return trimmed;
  return "";
}

function formatPkr(amount) {
  const num = Math.max(0, Math.round(Number(amount) || 0));
  return `Rs. ${num.toLocaleString("en-US")} PKR`;
}

function googleFontsHeadHtml() {
  return `<link rel="preconnect" href="https://fonts.googleapis.com" />
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
  <link href="https://fonts.googleapis.com/css2?family=Anton&family=Inter:wght@400;600&family=Noto+Nastaliq+Urdu:wght@500&family=Playfair+Display:wght@600&display=swap" rel="stylesheet" />`;
}

function faviconHeadHtml() {
  return `<link rel="icon" type="image/png" href="/pay/favicon.png" />
  <link rel="apple-touch-icon" href="/pay/favicon.png" />`;
}

export function renderRoseOrnamentSvg() {
  return `<svg class="rose-ornament" width="80" height="80" viewBox="0 0 40 40" aria-hidden="true">
 <ellipse cx="6" cy="30" rx="9" ry="4" fill="#2E8B3E" transform="rotate(-30 6 30)"/>
 <ellipse cx="34" cy="30" rx="9" ry="4" fill="#2E8B3E" transform="rotate(30 34 30)"/>
 <circle cx="20" cy="20" r="14" fill="#E0457B"/>
 <circle cx="20" cy="20" r="9" fill="#F58FB0" stroke="#8E1B45" stroke-width="1.5"/>
 <circle cx="20" cy="20" r="4" fill="#E0457B" stroke="#8E1B45" stroke-width="1.5"/>
</svg>`;
}

function buildLineItemsList(order = {}, itemNote = "Order items", totalPkr = 0) {
  if (Array.isArray(order.orderedItems) && order.orderedItems.length > 0) {
    return order.orderedItems.map((it) => {
      const qty = Math.max(1, Number(it?.quantity || 1));
      const rawName = String(it?.productName || it?.name || "Item").trim();
      const name = qty > 1 && !/^\d+\s*x\b/i.test(rawName) ? `${qty}x ${rawName}` : rawName;
      const linePrice = Number(it?.lineTotalPkr ?? it?.totalPrice ?? (Number(it?.unitPricePkr || it?.pricePkr || 0) * qty));
      return {
        name,
        priceText: linePrice > 0 ? formatPkr(linePrice) : formatPkr(totalPkr),
      };
    });
  }
  const parts = String(itemNote || "Order items")
    .split(/\s*,\s*|\s*;\s*/)
    .map((s) => s.trim())
    .filter(Boolean);
  if (parts.length <= 1) {
    return [{ name: parts[0] || "Order items", priceText: formatPkr(totalPkr) }];
  }
  return parts.map((part, idx) => ({
    name: part,
    priceText: idx === parts.length - 1 ? formatPkr(totalPkr) : "Included",
  }));
}

function baseCss() {
  return `
    :root {
      --sand:        #DCCB9E;
      --label:       #FBF3DC;
      --maroon:      #7A1F2B;
      --sign-yellow: #F2C230;
      --ribbon-blue: #1F5E8C;
      --black:       #111111;
      --ink:         #2B2416;
      --white:       #FFFFFF;
      --rose:        #E0457B;
      --rose-light:  #F58FB0;
      --rose-dark:   #8E1B45;
      --leaf:        #2E8B3E;
      --error:       #B3261E;

      --font-display: "Anton", Impact, sans-serif;
      --font-order:   "Playfair Display", Georgia, serif;
      --font-body:    "Inter", system-ui, -apple-system, sans-serif;
      --font-urdu:    "Noto Nastaliq Urdu", serif;

      --size-sign-shop:   54px;
      --size-sign-urdu:   40px;
      --size-ribbon-urdu: 24px;
      --size-order-title: 34px;
      --size-total-amt:   40px;
      --size-pay-heading: 28px;
      --size-method-name: 16px;
      --size-method-sub:  13px;
      --size-line-item:   15px;
      --size-btn:         22px;
    }

    *, *::before, *::after {
      box-sizing: border-box;
    }

    html, body {
      margin: 0;
      padding: 0;
      background: var(--sand);
      color: var(--ink);
      font-family: var(--font-body);
      font-weight: 400;
      min-height: 100vh;
      overflow-x: hidden;
    }

    body {
      padding: 40px 28px 48px;
    }

    a, button, input, select, textarea, label.pay-method-row, [tabindex] {
      transition: background-color 150ms ease, border-color 150ms ease, color 150ms ease;
    }

    a:focus-visible,
    button:focus-visible,
    input:focus-visible,
    select:focus-visible,
    textarea:focus-visible,
    label.pay-method-row:focus-within {
      outline: 3px solid var(--ink);
      outline-offset: 2px;
    }

    .bazaar-stage {
      max-width: 1040px;
      margin: 0 auto;
      display: flex;
      flex-direction: column;
      gap: 28px;
    }

    .bazaar-grid {
      display: grid;
      grid-template-columns: minmax(420px, 470px) minmax(350px, 390px);
      justify-content: space-between;
      align-items: start;
      gap: 36px;
    }

    .left-col {
      display: flex;
      flex-direction: column;
      gap: 24px;
      min-width: 0;
    }

    .right-col {
      display: flex;
      flex-direction: column;
      gap: 14px;
      transform: rotate(0.8deg);
      min-width: 0;
    }

    /* a) SIGNBOARD */
    .signboard {
      background: var(--sign-yellow);
      border: 5px solid var(--black);
      min-height: 120px;
      padding: 10px 28px;
      display: flex;
      flex-direction: row;
      justify-content: space-between;
      align-items: center;
      gap: 16px;
      transform: rotate(-2deg);
      color: var(--black);
    }

    .shop-name {
      font-family: var(--font-display);
      font-weight: 400;
      font-size: var(--size-sign-shop);
      line-height: 1.05;
      letter-spacing: 0.04em;
      text-transform: uppercase;
      margin: 0;
      color: var(--black);
      overflow-wrap: anywhere;
      word-break: break-word;
    }

    .signboard-urdu {
      font-family: var(--font-urdu);
      font-weight: 500;
      font-size: var(--size-sign-urdu);
      line-height: 2;
      color: var(--black);
      flex-shrink: 0;
      white-space: nowrap;
    }

    /* b) RIBBON */
    .urdu-ribbon {
      width: 100%;
      min-height: 62px;
      background: var(--ribbon-blue);
      color: var(--white);
      border-top: 4px solid var(--white);
      border-bottom: 4px solid var(--white);
      border-left: none;
      border-right: none;
      outline: 2px solid var(--ribbon-blue);
      display: flex;
      align-items: center;
      justify-content: center;
      text-align: center;
      padding: 2px 18px;
      font-family: var(--font-urdu);
      font-weight: 500;
      font-size: var(--size-ribbon-urdu);
      line-height: 2;
      transform: rotate(1.2deg);
    }

    /* c) ORDER LABEL CARD */
    .order-label-card {
      width: 100%;
      max-width: 380px;
      min-height: 300px;
      background: var(--label);
      border: 3px double var(--maroon);
      outline: 2px solid var(--maroon);
      outline-offset: 3px;
      padding: 24px;
      color: var(--maroon);
      display: flex;
      flex-direction: column;
      gap: 12px;
      transform: rotate(-1deg);
    }

    .order-label-title {
      font-family: var(--font-order);
      font-weight: 600;
      font-size: var(--size-order-title);
      line-height: 1.2;
      color: var(--maroon);
      text-align: center;
      margin: 0;
      padding-bottom: 8px;
      border-bottom: 2px solid var(--maroon);
      overflow-wrap: anywhere;
    }

    .order-meta-bar {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;
      font-size: 13px;
      font-weight: 600;
      color: var(--maroon);
      border-bottom: 1px solid var(--maroon);
      padding-bottom: 8px;
    }

    .order-line-items {
      display: flex;
      flex-direction: column;
      gap: 8px;
      margin: 4px 0;
    }

    .order-line-item {
      display: flex;
      flex-direction: row;
      justify-content: space-between;
      align-items: baseline;
      gap: 12px;
      font-size: var(--size-line-item);
      color: var(--maroon);
    }

    .order-line-name {
      font-weight: 600;
      overflow-wrap: anywhere;
    }

    .order-line-price {
      font-weight: 600;
      white-space: nowrap;
      flex-shrink: 0;
    }

    .order-total-row {
      margin-top: auto;
      border-top: 2px solid var(--maroon);
      padding-top: 10px;
      display: flex;
      justify-content: space-between;
      align-items: baseline;
      gap: 12px;
      color: var(--maroon);
    }

    .order-total-label {
      font-family: var(--font-body);
      font-weight: 600;
      font-size: 16px;
    }

    .total-amt {
      font-family: var(--font-display);
      font-weight: 400;
      font-size: var(--size-total-amt);
      line-height: 1.05;
      letter-spacing: 0.03em;
      color: var(--maroon);
      text-transform: uppercase;
      text-align: right;
      overflow-wrap: anywhere;
    }

    /* RIGHT COLUMN HEADINGS & PAYMENT METHOD ROWS */
    .pay-col-heading {
      font-family: var(--font-display);
      font-weight: 400;
      font-size: var(--size-pay-heading);
      letter-spacing: 0.04em;
      text-transform: uppercase;
      color: var(--maroon);
      margin: 0 0 2px;
      line-height: 1.15;
    }

    .pay-methods-list {
      display: flex;
      flex-direction: column;
      gap: 7px;
    }

    label.pay-method-row {
      min-height: 58px;
      padding: 6px 16px;
      display: flex;
      flex-direction: row;
      align-items: center;
      gap: 14px;
      background: var(--label);
      cursor: pointer;
      border-radius: 0;
      border: 1px solid var(--maroon);
      margin: 0;
      color: var(--ink);
    }

    label.pay-method-row:hover {
      background: #F6EBCB;
    }

    label.pay-method-row.selected,
    label.pay-method-row:has(input[type="radio"]:checked) {
      border: 3px solid var(--maroon);
      padding: 4px 14px;
    }

    label.pay-method-row input[type="radio"] {
      width: 18px;
      height: 18px;
      margin: 0;
      accent-color: var(--maroon);
      flex-shrink: 0;
      cursor: pointer;
    }

    .pay-method-text {
      display: flex;
      flex-direction: column;
      gap: 2px;
      min-width: 0;
      flex: 1;
    }

    .pay-method-name {
      font-family: var(--font-body);
      font-size: var(--size-method-name);
      font-weight: 600;
      color: var(--maroon);
      line-height: 1.25;
    }

    .pay-method-sub {
      font-family: var(--font-body);
      font-size: var(--size-method-sub);
      font-weight: 400;
      color: var(--ink);
      opacity: 0.85;
      line-height: 1.3;
    }

    /* PRIMARY BUTTON */
    .btn,
    .btn-primary,
    .btn-safepay {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      width: 100%;
      min-height: 54px;
      padding: 10px 18px;
      background: var(--maroon);
      color: var(--label);
      font-family: var(--font-display);
      font-size: var(--size-btn);
      font-weight: 400;
      text-transform: uppercase;
      letter-spacing: 0.08em;
      border: none;
      border-radius: 0;
      cursor: pointer;
      text-decoration: none;
      text-align: center;
    }

    .btn:hover,
    .btn-primary:hover,
    .btn-safepay:hover {
      background: #651823;
    }

    .btn:active,
    .btn-primary:active,
    .btn-safepay:active {
      transform: translateY(1px);
    }

    .btn:disabled,
    .btn-primary:disabled,
    .btn-safepay:disabled {
      background: #B9A98A;
      color: #6B6350;
      cursor: not-allowed;
      transform: none;
    }

    .btn-outline {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      min-height: 44px;
      padding: 8px 14px;
      background: var(--label);
      color: var(--maroon);
      border: 2px solid var(--maroon);
      border-radius: 0;
      font-family: var(--font-body);
      font-size: 13px;
      font-weight: 600;
      text-transform: uppercase;
      letter-spacing: 0.03em;
      cursor: pointer;
      text-decoration: none;
      width: auto;
    }

    .btn-outline:hover {
      background: #F6EBCB;
    }

    .btn-outline.btn-danger {
      color: var(--error);
      border-color: var(--error);
    }

    /* PANELS & CARDS */
    .card,
    .method-panel {
      background: var(--label);
      border: 2px solid var(--maroon);
      border-radius: 0;
      padding: 18px;
      color: var(--ink);
    }

    .brand-bar {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 10px;
      flex-wrap: wrap;
      margin-bottom: 10px;
    }

    .pill {
      display: inline-flex;
      align-items: center;
      padding: 4px 10px;
      border-radius: 0;
      font-family: var(--font-body);
      font-size: 12px;
      font-weight: 600;
      text-transform: uppercase;
      letter-spacing: 0.04em;
      border: 2px solid var(--maroon);
      background: var(--label);
      color: var(--maroon);
    }

    .pill-ok {
      border-color: var(--leaf);
      color: var(--leaf);
    }

    .pill-warn {
      border-color: var(--maroon);
      background: var(--sign-yellow);
      color: var(--black);
    }

    .pill-bad {
      border-color: var(--error);
      color: var(--error);
    }

    .pill-brand {
      border-color: var(--maroon);
      color: var(--maroon);
    }

    /* TEXT INPUTS & FORMS */
    .field-label,
    form label:not(.pay-method-row) {
      display: block;
      font-family: var(--font-body);
      font-size: 13px;
      font-weight: 600;
      color: var(--maroon);
      margin: 12px 0 6px;
    }

    input[type="text"],
    input[type="number"],
    select,
    textarea {
      width: 100%;
      min-height: 48px;
      background: var(--label);
      border: 2px solid var(--maroon);
      border-radius: 0;
      padding: 0 14px;
      font-family: var(--font-body);
      font-size: 16px;
      color: var(--ink);
    }

    textarea {
      min-height: 88px;
      padding: 10px 14px;
      resize: vertical;
    }

    input.input-error,
    textarea.input-error,
    select.input-error {
      border-color: var(--error);
    }

    .field-error {
      font-size: 13px;
      color: var(--error);
      font-weight: 600;
      margin-top: 4px;
    }

    /* BANNERS & ACCOUNT DETAILS */
    .banner {
      padding: 12px 14px;
      border-radius: 0;
      border: 2px solid var(--maroon);
      background: var(--label);
      color: var(--ink);
      font-size: 13px;
      line-height: 1.45;
      margin-top: 10px;
    }

    .banner-demo {
      border-color: var(--ribbon-blue);
      color: var(--ink);
    }

    .banner-warn {
      border-color: var(--maroon);
      color: var(--ink);
    }

    .banner-ok {
      border-color: var(--leaf);
      color: var(--ink);
    }

    .banner-bad {
      border-color: var(--error);
      color: var(--error);
    }

    .acct-box {
      display: flex;
      flex-direction: column;
      gap: 8px;
      background: var(--label);
      border: 2px solid var(--maroon);
      padding: 14px;
      margin: 10px 0;
    }

    .acct-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 10px;
      flex-wrap: wrap;
      font-size: 14px;
    }

    .summary-grid {
      display: grid;
      grid-template-columns: 1fr auto;
      gap: 8px 14px;
      background: var(--label);
      border: 2px solid var(--maroon);
      padding: 14px;
      margin-top: 10px;
      font-size: 14px;
    }

    .summary-label {
      color: var(--maroon);
      font-weight: 600;
    }

    .summary-val {
      text-align: right;
      font-weight: 600;
      color: var(--ink);
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
      font-weight: 600;
    }

    .qr-box {
      text-align: center;
      margin: 12px 0;
    }

    .qr-box img {
      width: 148px;
      height: 148px;
      border: 2px solid var(--maroon);
      padding: 6px;
      background: var(--white);
    }

    .ornament-row {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 10px;
      margin-top: 8px;
      pointer-events: none;
    }

    .rose-ornament {
      width: 80px;
      height: 80px;
      display: block;
      pointer-events: none;
    }

    .footer-note {
      text-align: center;
      font-size: 13px;
      color: var(--ink);
      margin: 4px 0 0;
    }

    h1 {
      font-family: var(--font-order);
      font-size: 28px;
      font-weight: 600;
      color: var(--maroon);
      margin: 0 0 8px;
      line-height: 1.25;
    }

    h2 {
      font-family: var(--font-display);
      font-size: 20px;
      font-weight: 400;
      letter-spacing: 0.04em;
      text-transform: uppercase;
      color: var(--maroon);
      margin: 0 0 6px;
    }

    p {
      font-size: 14px;
      line-height: 1.5;
      margin: 0;
      color: var(--ink);
    }

    .hidden {
      display: none !important;
    }

    /* TABLET & SINGLE COLUMN: 640px to 1023px */
    @media (max-width: 1023px) {
      body {
        padding: 28px 20px 40px;
      }
      .bazaar-stage {
        max-width: 560px;
      }
      .bazaar-grid {
        grid-template-columns: 1fr;
        gap: 24px;
      }
      .signboard {
        transform: rotate(-1deg);
      }
      .urdu-ribbon {
        transform: rotate(0.6deg);
      }
      .order-label-card {
        max-width: 100%;
        transform: rotate(-0.5deg);
      }
      .right-col {
        transform: rotate(0.4deg);
      }
    }

    /* MOBILE: below 640px */
    @media (max-width: 639px) {
      :root {
        --size-sign-shop:   36px;
        --size-sign-urdu:   30px;
        --size-ribbon-urdu: 20px;
        --size-order-title: 28px;
        --size-total-amt:   34px;
      }
      body {
        padding: 20px 16px 36px;
      }
      .signboard {
        min-height: 96px;
        padding: 10px 18px;
      }
      .shop-name {
        display: -webkit-box;
        -webkit-line-clamp: 2;
        -webkit-box-orient: vertical;
        overflow: hidden;
        text-overflow: ellipsis;
      }
      label.pay-method-row {
        min-height: 56px;
      }
    }

    /* VERY SMALL SCREENS: below 420px */
    @media (max-width: 419px) {
      .signboard,
      .urdu-ribbon,
      .order-label-card,
      .right-col {
        transform: none;
      }
    }

    @media (prefers-reduced-motion: reduce) {
      *, *::before, *::after {
        transition-duration: 0.01ms !important;
        animation-duration: 0.01ms !important;
      }
    }
  `;
}

/**
 * Renders an outcome / confirmation / error / digital receipt page cleanly.
 */
export function renderOutcomePage({
  title,
  heading,
  message,
  tone = "info",
  order = null,
  shopProfile = null,
  paymentRef = "",
  paymentMode = "",
  actionLink = null,
  extraDetailHtml = "",
}) {
  const pillClass =
    tone === "ok"
      ? "pill-ok"
      : tone === "bad"
      ? "pill-bad"
      : tone === "warn"
      ? "pill-warn"
      : "pill-brand";
  const badgeText =
    tone === "ok"
      ? "VERIFIED PAID"
      : tone === "bad"
      ? "ATTENTION"
      : tone === "warn"
      ? "ACTION NEEDED"
      : "SELLER SHIELD PAY";

  const orderRef = String(order?.orderRef || order?.id || "").trim();
  const amountPkr = Math.max(0, Math.round(Number(order?.amount ?? order?.totalAmount ?? 0)));
  const shopName = String(shopProfile?.shopName || "Seller Shield").trim();
  const safeHref = actionLink ? sanitizeHref(actionLink.href) : "";
  const actionHtml = safeHref
    ? `<p style="margin-top:16px"><a class="btn btn-primary" href="${escapeHtml(safeHref)}">${escapeHtml(actionLink.label || "Continue")}</a></p>`
    : "";

  const receiptCardHtml =
    orderRef || amountPkr > 0 || paymentRef
      ? `<div class="summary-grid" style="margin-top:14px">
           ${shopName ? `<div class="summary-label">Shop</div><div class="summary-val">${escapeHtml(shopName)}</div>` : ""}
           ${orderRef ? `<div class="summary-label">Order Ref</div><div class="summary-val mono">${escapeHtml(orderRef)}</div>` : ""}
           ${order?.itemNote ? `<div class="summary-label">Items</div><div class="summary-val">${escapeHtml(order.itemNote)}</div>` : ""}
           ${amountPkr > 0 ? `<div class="summary-label">Amount</div><div class="summary-val">${escapeHtml(formatPkr(amountPkr))}</div>` : ""}
           ${paymentRef ? `<div class="summary-label">Payment Ref</div><div class="summary-val mono">${escapeHtml(paymentRef)}</div>` : ""}
           ${paymentMode ? `<div class="summary-label">Verification Mode</div><div class="summary-val">${escapeHtml(paymentMode)}</div>` : ""}
         </div>`
      : "";

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>${escapeHtml(title)} | Seller Shield</title>
  ${faviconHeadHtml()}
  ${googleFontsHeadHtml()}
  <style>${baseCss()}</style>
</head>
<body>
  <main class="bazaar-stage" style="max-width:560px">
    <header class="signboard">
      <div class="shop-name">${escapeHtml(shopName)}</div>
      <span class="signboard-urdu" lang="ur" dir="rtl" aria-hidden="true">${DEFAULT_URDU_SHOP_WORD}</span>
    </header>

    <section class="order-label-card" style="max-width:100%;min-height:auto">
      <div class="brand-bar">
        <span class="pill ${pillClass}">${escapeHtml(badgeText)}</span>
        ${orderRef ? `<span class="mono" style="font-size:13px;color:var(--maroon)">${escapeHtml(orderRef)}</span>` : ""}
      </div>
      <h1 class="order-label-title" style="text-align:left">${escapeHtml(heading)}</h1>
      <p>${escapeHtml(message)}</p>
      ${receiptCardHtml}
      ${extraDetailHtml || ""}
      ${actionHtml}
    </section>

    <div class="ornament-row">
      ${renderRoseOrnamentSvg()}
      <p class="footer-note">Protected by Seller Shield Verification &bull; HTTPS Secured</p>
    </div>
  </main>
</body>
</html>`;
}

/**
 * Interactive checkout & on-site receipt verification portal served on /pay/<payToken>.
 */
export function renderCheckoutPortalPage({
  order = {},
  shopProfile = {},
  paymentMode = "demo_sandbox",
  demoEnabled = true,
  qrDataUrl = "",
  payToken = "",
  checkCode = "",
  safepayInitError = "",
  nonce = "",
}) {
  const shopName = String(shopProfile.shopName || "Seller Shield Merchant").trim();
  const orderRef = String(order.orderRef || order.id || "").trim();
  const itemNote = String(order.itemNote || "Order items").trim();
  const customerName = String(order.customerName || "Valued Customer").trim();
  const totalPkr = Math.max(0, Math.round(Number(order.amount ?? order.totalAmount ?? 0)));
  const paidPkr = Math.max(0, Math.round(Number(order.paidAmount ?? 0)));
  const remainingPkr = Math.max(0, totalPkr - paidPkr);
  const duePkr = remainingPkr > 0 ? remainingPkr : totalPkr;
  const dueFormattedNum = duePkr.toLocaleString("en-US");

  const accountNumber = String(shopProfile.accountNumber || "").trim();
  const accountTitle = String(shopProfile.accountTitle || "").trim();
  const walletMethod = formatPaymentMethodDisplay(shopProfile.paymentMethod);

  const supportsOnlineSafepay =
    paymentMode === "safepay_sandbox" ||
    paymentMode === "safepay_production" ||
    paymentMode === "demo_sandbox" ||
    paymentMode === "mock";

  const useDemoOption =
    demoEnabled && (paymentMode === "safepay_sandbox" || paymentMode === "demo_sandbox");

  const modeBadge =
    paymentMode === "safepay_production"
      ? { cls: "pill-ok", text: "SAFEPAY VERIFIED" }
      : paymentMode === "safepay_sandbox"
      ? { cls: "pill-brand", text: "SAFEPAY GATEWAY" }
      : paymentMode === "demo_sandbox"
      ? { cls: "pill-warn", text: "SAFEPAY DEMO GATEWAY" }
      : paymentMode === "mock"
      ? { cls: "pill-brand", text: "HOSTED CHECKOUT" }
      : { cls: "pill-brand", text: "ON-SITE TID VERIFY" };

  const gatewayErrHtml = safepayInitError
    ? `<div class="banner banner-warn">${escapeHtml(safepayInitError)}</div>`
    : "";

  const safepayCtaLabel = `PAY Rs ${dueFormattedNum} (${escapeHtml(formatPkr(duePkr))})`;

  const lineItems = buildLineItemsList(order, itemNote, totalPkr);
  const lineItemsHtml = lineItems
    .map(
      (item) => `<div class="order-line-item">
          <span class="order-line-name">${escapeHtml(item.name)}</span>
          <span class="order-line-price">${escapeHtml(item.priceText)}</span>
        </div>`
    )
    .join("");

  const onlineMethodLabel =
    paymentMode === "mock" ? "Hosted Online Checkout" : "Safepay Payment Gateway";
  const onlineMethodSub = "Visa, Mastercard, Mobile Wallet (Auto-Verified)";

  const defaultSelectTransfer = !supportsOnlineSafepay || Boolean(safepayInitError);

  const primaryOnlineRowHtml = supportsOnlineSafepay
    ? useDemoOption
      ? `<label class="pay-method-row${defaultSelectTransfer ? "" : " selected"}" id="rowMethodDemo" for="radioMethodDemo">
           <input type="radio" name="paymentWayChoice" id="radioMethodDemo" value="demo"${defaultSelectTransfer ? "" : " checked"} />
           <span class="pay-method-text">
             <span class="pay-method-name">Launch Safepay Demo Card / Wallet UI</span>
             <span class="pay-method-sub">Test Creds: 4111... / OTP 123456</span>
           </span>
         </label>`
      : `<label class="pay-method-row${defaultSelectTransfer ? "" : " selected"}" id="rowMethodOnline" for="radioMethodOnline">
           <input type="radio" name="paymentWayChoice" id="radioMethodOnline" value="online"${defaultSelectTransfer ? "" : " checked"} />
           <span class="pay-method-text">
             <span class="pay-method-name">${escapeHtml(onlineMethodLabel)}</span>
             <span class="pay-method-sub">${escapeHtml(onlineMethodSub)}</span>
           </span>
         </label>`
    : "";

  const transferSub = accountNumber
    ? `${walletMethod} (${String(shopProfile.paymentMethod || "EASYPAISA")}) - Paste SMS or TID`
    : "Transfer to shop account & verify official SMS / TID";

  const transferRowHtml = `<label class="pay-method-row${defaultSelectTransfer ? " selected" : ""}" id="rowMethodTransfer" for="radioMethodTransfer">
      <input type="radio" name="paymentWayChoice" id="radioMethodTransfer" value="transfer"${defaultSelectTransfer ? " checked" : ""} />
      <span class="pay-method-text">
        <span class="pay-method-name">Direct Transfer &amp; Official TID Verification</span>
        <span class="pay-method-sub">${escapeHtml(transferSub)}</span>
      </span>
    </label>`;

  const safepayCardHtml = supportsOnlineSafepay
    ? `<section id="safepayCard"${defaultSelectTransfer ? ' class="hidden"' : ""}>
         <form method="POST" action="/pay/${escapeHtml(payToken)}/safepay" id="safepayPrimaryForm">
           <input type="hidden" name="mode" id="safepayModeInput" value="${useDemoOption ? "demo" : ""}" />
           <button type="submit" class="btn btn-safepay" id="primaryGatewayPayBtn">${safepayCtaLabel}</button>
         </form>
       </section>`
    : "";

  const walletBlockHtml = accountNumber
    ? `<div class="acct-box">
         <div class="acct-row">
           <span class="summary-label">Method</span>
           <strong>${escapeHtml(walletMethod)} (${escapeHtml(String(shopProfile.paymentMethod || "EASYPAISA"))})</strong>
         </div>
         <div class="acct-row">
           <span class="summary-label">Account / IBAN</span>
           <span style="display:flex;align-items:center;gap:8px">
             <span class="mono" id="accNumText">${escapeHtml(accountNumber)}</span>
             <button type="button" class="btn-outline" id="copyAccBtn">Copy</button>
           </span>
         </div>
         ${accountTitle ? `<div class="acct-row"><span class="summary-label">Account Title</span><strong>${escapeHtml(accountTitle)}</strong></div>` : ""}
         <div class="acct-row">
           <span class="summary-label">Exact Amount</span>
           <span style="display:flex;align-items:center;gap:8px">
             <span class="mono" id="amtText">${escapeHtml(String(duePkr))}</span>
             <button type="button" class="btn-outline" id="copyAmtBtn">Copy Rs.</button>
           </span>
         </div>
       </div>`
    : `<div class="banner banner-warn"><strong>Payment Account:</strong> Please message the shop on WhatsApp for direct transfer account details, or use Online Checkout above.</div>`;

  const qrBlockHtml = qrDataUrl
    ? `<div class="qr-box">
         <img src="${escapeHtml(qrDataUrl)}" alt="Order Payment QR" />
         <p style="font-size:12px;margin-top:4px">Scan QR or share this checkout page</p>
       </div>`
    : "";

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Pay Order ${escapeHtml(orderRef)} | ${escapeHtml(shopName)}</title>
  ${faviconHeadHtml()}
  ${googleFontsHeadHtml()}
  <style>${baseCss()}</style>
</head>
<body>
  <main class="bazaar-stage">
    <div class="bazaar-grid">
      <div class="left-col">
        <header class="signboard">
          <h1 class="shop-name">${escapeHtml(shopName)}</h1>
          <span class="signboard-urdu" lang="ur" dir="rtl" aria-hidden="true">${DEFAULT_URDU_SHOP_WORD}</span>
        </header>

        <section class="order-label-card" id="orderSummaryCard">
          <h2 class="order-label-title">ORDER #${escapeHtml(orderRef)}</h2>

          <div class="order-meta-bar">
            <span>Buyer: ${escapeHtml(customerName)}${checkCode ? ` &bull; Code ${escapeHtml(checkCode)}` : ""}</span>
            <span class="pill ${modeBadge.cls}" id="liveStatusPill">${escapeHtml(modeBadge.text)}</span>
          </div>

          <div class="order-line-items">
            ${lineItemsHtml}
            ${paidPkr > 0 ? `<div class="order-line-item"><span class="order-line-name">Already Paid</span><span class="order-line-price">${escapeHtml(formatPkr(paidPkr))}</span></div>` : ""}
          </div>

          <div class="order-total-row">
            <span class="order-total-label">Total</span>
            <span class="total-amt">${escapeHtml(formatPkr(duePkr))}</span>
          </div>
        </section>

        ${gatewayErrHtml}
      </div>

      <div class="right-col">
        <section class="card hidden" id="paidCelebrationCard">
          <div class="brand-bar">
            <h2>Payment Confirmed &amp; Verified</h2>
            <span class="pill pill-ok">PAID</span>
          </div>
          <p id="paidSummaryText">Your order ${escapeHtml(orderRef)} is confirmed paid! You will receive confirmation on WhatsApp.</p>
          <div class="summary-grid" style="margin-top:12px">
            <div class="summary-label">Order Ref</div>
            <div class="summary-val mono">${escapeHtml(orderRef)}</div>
            <div class="summary-label">Verified Ref</div>
            <div class="summary-val mono" id="paidRefValue">-</div>
            <div class="summary-label">Amount Paid</div>
            <div class="summary-val">${escapeHtml(formatPkr(totalPkr))}</div>
          </div>
        </section>

        <div id="checkoutControls" style="display:flex;flex-direction:column;gap:12px">
          <h2 class="pay-col-heading">CHOOSE YOUR WAY TO PAY</h2>

          <div class="pay-methods-list" role="radiogroup" aria-label="Choose your way to pay">
            ${primaryOnlineRowHtml}
            ${transferRowHtml}
          </div>

          ${safepayCardHtml}

          <section class="method-panel${supportsOnlineSafepay && !defaultSelectTransfer ? " hidden" : ""}" id="directTransferPanel">
            <div class="brand-bar" style="margin-bottom:4px">
              <h2>${supportsOnlineSafepay ? "Direct Transfer &amp; Official TID Verification" : "Pay &amp; Verify via Official SMS / TID"}</h2>
              <span class="pill pill-brand">Instant Check</span>
            </div>
            <p>Transfer the exact amount to the shop account below and paste your official bank/wallet confirmation SMS or Transaction ID (TID) for instant verification.</p>

            ${walletBlockHtml}
            ${qrBlockHtml}

            <form id="verifyForm">
              <label for="smsText">Official Confirmation SMS (3737 / 8558 / Bank)</label>
              <textarea id="smsText" placeholder="Paste full payment SMS here (e.g. You have received Rs. 250 from ... TID: 1234567890)"></textarea>

              <label for="tidInput">Transaction ID / TID (optional helper)</label>
              <input type="text" id="tidInput" placeholder="e.g. 123456789012" maxlength="64" />

              <button type="submit" class="btn btn-primary" id="verifySubmitBtn" style="margin-top:14px">PAY Rs ${escapeHtml(dueFormattedNum)} &bull; Verify Payment On-Site</button>
            </form>

            <div id="verifyResult" class="hidden" style="margin-top:14px"></div>
          </section>
        </div>
      </div>
    </div>

    <div class="ornament-row">
      ${renderRoseOrnamentSvg()}
      <p class="footer-note">Powered by Seller Shield &bull; Amounts locked to seller order ${escapeHtml(orderRef)}</p>
    </div>
  </main>

  <script nonce="${escapeHtml(nonce)}">
    (function(){
      var payToken = ${JSON.stringify(payToken)};
      var radioOnline = document.getElementById("radioMethodOnline");
      var radioDemo = document.getElementById("radioMethodDemo");
      var radioTransfer = document.getElementById("radioMethodTransfer");
      var rowOnline = document.getElementById("rowMethodOnline");
      var rowDemo = document.getElementById("rowMethodDemo");
      var rowTransfer = document.getElementById("rowMethodTransfer");
      var safepayCard = document.getElementById("safepayCard");
      var transferPanel = document.getElementById("directTransferPanel");
      var safepayModeInput = document.getElementById("safepayModeInput");

      function syncMethodSelection() {
        var isOnline = Boolean(radioOnline && radioOnline.checked);
        var isDemo = Boolean(radioDemo && radioDemo.checked);
        var isTransfer = Boolean(radioTransfer && radioTransfer.checked);
        if (rowOnline) rowOnline.classList.toggle("selected", isOnline);
        if (rowDemo) rowDemo.classList.toggle("selected", isDemo);
        if (rowTransfer) rowTransfer.classList.toggle("selected", isTransfer);
        if (safepayModeInput) {
          safepayModeInput.value = isDemo ? "demo" : "";
        }
        if (safepayCard) safepayCard.classList.toggle("hidden", isTransfer);
        if (transferPanel && (radioOnline || radioDemo)) {
          transferPanel.classList.toggle("hidden", !isTransfer);
        }
      }

      [radioOnline, radioDemo, radioTransfer].forEach(function(r){
        if (r) r.addEventListener("change", syncMethodSelection);
      });
      syncMethodSelection();

      var accBtn = document.getElementById("copyAccBtn");
      if (accBtn) {
        accBtn.addEventListener("click", function(){
          var t = document.getElementById("accNumText")?.textContent || "";
          navigator.clipboard?.writeText(t).then(function(){ accBtn.textContent = "Copied!"; setTimeout(function(){ accBtn.textContent = "Copy"; }, 1800); });
        });
      }
      var amtBtn = document.getElementById("copyAmtBtn");
      if (amtBtn) {
        amtBtn.addEventListener("click", function(){
          var t = document.getElementById("amtText")?.textContent || "";
          navigator.clipboard?.writeText(t).then(function(){ amtBtn.textContent = "Copied!"; setTimeout(function(){ amtBtn.textContent = "Copy Rs."; }, 1800); });
        });
      }

      function markPagePaid(ref, summary) {
        var card = document.getElementById("paidCelebrationCard");
        var controls = document.getElementById("checkoutControls");
        var pill = document.getElementById("liveStatusPill");
        if (card) card.classList.remove("hidden");
        if (controls) controls.classList.add("hidden");
        if (pill) { pill.textContent = "PAID & VERIFIED"; pill.className = "pill pill-ok"; }
        if (ref) { var refEl = document.getElementById("paidRefValue"); if (refEl) refEl.textContent = ref; }
        if (summary) { var sumEl = document.getElementById("paidSummaryText"); if (sumEl) sumEl.textContent = summary; }
      }

      var form = document.getElementById("verifyForm");
      var submitBtn = document.getElementById("verifySubmitBtn");
      var resultBox = document.getElementById("verifyResult");
      var defaultVerifyLabel = submitBtn ? submitBtn.textContent : "Verify Payment On-Site";

      if (form) {
        form.addEventListener("submit", async function(ev){
          ev.preventDefault();
          var smsText = String(document.getElementById("smsText")?.value || "").trim();
          var tid = String(document.getElementById("tidInput")?.value || "").trim();

          if (!smsText && !tid) {
            resultBox.className = "banner banner-bad";
            resultBox.textContent = "Please paste your official payment SMS or enter Transaction ID.";
            resultBox.classList.remove("hidden");
            return;
          }

          submitBtn.disabled = true;
          submitBtn.textContent = "Verifying with Seller Shield...";
          resultBox.classList.add("hidden");

          try {
            var res = await fetch("/pay/" + encodeURIComponent(payToken) + "/verify-proof", {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({
                smsText: smsText,
                transactionId: tid
              })
            });
            var data = await res.json().catch(function(){ return {}; });
            if (data.paid) {
              markPagePaid(data.transactionId || "VERIFIED", data.summaryEn || "Payment verified!");
              return;
            }
            var cls = data.verdict === "SCAM_ALERT" ? "banner-bad" : "banner-warn";
            resultBox.className = "banner " + cls;
            resultBox.textContent = "";
            var strong = document.createElement("strong");
            strong.textContent = (data.verdict === "SCAM_ALERT" ? "Verification Rejected: " : "Verification Update: ");
            resultBox.appendChild(strong);
            resultBox.appendChild(document.createTextNode(data.summaryEn || data.error || "Could not verify payment."));
            if (Array.isArray(data.redFlags) && data.redFlags.length > 0) {
              var ul = document.createElement("ul");
              ul.style.margin = "8px 0 0 18px";
              data.redFlags.forEach(function(flag){
                var li = document.createElement("li");
                li.textContent = flag;
                ul.appendChild(li);
              });
              resultBox.appendChild(ul);
            }
            resultBox.classList.remove("hidden");
          } catch (err) {
            resultBox.className = "banner banner-bad";
            resultBox.textContent = "Network error while checking proof. Please try again.";
            resultBox.classList.remove("hidden");
          } finally {
            submitBtn.disabled = false;
            submitBtn.textContent = defaultVerifyLabel;
          }
        });
      }

      // Live status poll (catches WhatsApp receipt confirmations or Safepay tab completions)
      var pollTimer = setInterval(function(){
        fetch("/pay/" + encodeURIComponent(payToken) + "/status")
          .then(function(r){ return r.ok ? r.json() : null; })
          .then(function(st){
            if (st && st.paid) {
              clearInterval(pollTimer);
              markPagePaid(st.paymentRef || "PAID", "Order is confirmed PAID! Confirmation has been sent on WhatsApp.");
            }
          })
          .catch(function(){});
      }, 4000);
    })();
  </script>
</body>
</html>`;
}

/**
 * Interactive Safepay Demo Gateway UI when no real merchant keys are set yet.
 */
export function renderDemoSafepayGatewayPage({
  order = {},
  shopProfile = {},
  payToken = "",
  tracker = "",
  sig = "",
  nonce = "",
}) {
  const shopName = String(shopProfile.shopName || "Seller Shield Merchant").trim();
  const orderRef = String(order.orderRef || order.id || "").trim();
  const itemNote = String(order.itemNote || "Order items").trim();
  const customerName = String(order.customerName || "Valued Customer").trim();
  const amountPkr = Math.max(0, Math.round(Number(order.amount ?? order.totalAmount ?? 0)));
  const amountFormattedNum = amountPkr.toLocaleString("en-US");
  const lineItems = buildLineItemsList(order, itemNote, amountPkr);
  const lineItemsHtml = lineItems
    .map(
      (item) => `<div class="order-line-item">
          <span class="order-line-name">${escapeHtml(item.name)}</span>
          <span class="order-line-price">${escapeHtml(item.priceText)}</span>
        </div>`
    )
    .join("");

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Safepay Demo Checkout | ${escapeHtml(shopName)}</title>
  ${faviconHeadHtml()}
  ${googleFontsHeadHtml()}
  <style>${baseCss()}</style>
</head>
<body>
  <main class="bazaar-stage">
    <div class="bazaar-grid">
      <div class="left-col">
        <header class="signboard">
          <div class="shop-name">${escapeHtml(shopName)}</div>
          <span class="signboard-urdu" lang="ur" dir="rtl" aria-hidden="true">${DEFAULT_URDU_SHOP_WORD}</span>
        </header>

        <section class="order-label-card">
          <h2 class="order-label-title">ORDER #${escapeHtml(orderRef)}</h2>

          <div class="order-meta-bar">
            <span>Tracker: <span class="mono">${escapeHtml(tracker)}</span></span>
            <span class="pill pill-warn">DEMO CHECKOUT</span>
          </div>

          <div class="order-line-items">
            ${lineItemsHtml}
          </div>

          <div class="order-total-row">
            <span class="order-total-label">Total</span>
            <span class="total-amt">${escapeHtml(formatPkr(amountPkr))}</span>
          </div>
        </section>

        <div class="banner banner-demo">
          <strong>Safepay Demo Checkout:</strong> No real money will be charged. Pre-filled test credentials are ready (OTP <span class="mono">123456</span>) for end-to-end payment + WhatsApp verification.
        </div>
      </div>

      <div class="right-col">
        <h1 class="pay-col-heading">CHOOSE YOUR WAY TO PAY</h1>

        <div class="pay-methods-list" role="radiogroup" aria-label="Choose demo payment method">
          <label class="pay-method-row selected" id="tabCard" for="radioDemoCard">
            <input type="radio" name="demoMethodRadio" id="radioDemoCard" value="card" checked />
            <span class="pay-method-text">
              <span class="pay-method-name">Test Visa / Mastercard</span>
              <span class="pay-method-sub">Visa, Mastercard (3DS Test OTP 123456)</span>
            </span>
          </label>

          <label class="pay-method-row" id="tabWallet" for="radioDemoWallet">
            <input type="radio" name="demoMethodRadio" id="radioDemoWallet" value="wallet" />
            <span class="pay-method-text">
              <span class="pay-method-name">Test Mobile Wallet</span>
              <span class="pay-method-sub">Approve in the app (EasyPaisa, JazzCash, SadaPay, NayaPay)</span>
            </span>
          </label>
        </div>

        <form method="POST" action="/pay/demo-checkout/${escapeHtml(payToken)}/complete" class="method-panel">
          <input type="hidden" name="tracker" value="${escapeHtml(tracker)}" />
          <input type="hidden" name="sig" value="${escapeHtml(sig)}" />
          <input type="hidden" name="method" id="demoMethodField" value="card" />

          <div id="cardFields">
            <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:8px">
              <button type="button" class="btn-outline" id="presetVisaBtn">Visa Success (4111...)</button>
              <button type="button" class="btn-outline" id="presetMcBtn">Mastercard (5500...)</button>
              <button type="button" class="btn-outline btn-danger" id="presetDeclineBtn">Declined Card (4000...)</button>
            </div>
            <label for="cardHolderInput">Cardholder Name</label>
            <input type="text" id="cardHolderInput" name="cardHolder" value="${escapeHtml(customerName)}" maxlength="80" />
            <label for="cardNumInput">Test Card Number</label>
            <input type="text" id="cardNumInput" name="cardNumber" value="4111 1111 1111 1111" maxlength="23" class="mono" />
            <div style="display:grid;grid-template-columns:1fr 1fr;gap:10px">
              <div><label for="cardExpInput">Expiry</label><input type="text" id="cardExpInput" name="cardExpiry" value="12/28" maxlength="5" class="mono" /></div>
              <div><label for="cardCvvInput">CVV</label><input type="text" id="cardCvvInput" name="cardCvv" value="123" maxlength="4" class="mono" /></div>
            </div>
          </div>

          <div id="walletFields" class="hidden">
            <label for="walletProviderSelect">Demo Mobile Wallet</label>
            <select id="walletProviderSelect" name="walletProvider">
              <option value="EasyPaisa">EasyPaisa</option>
              <option value="JazzCash">JazzCash</option>
              <option value="SadaPay">SadaPay</option>
              <option value="NayaPay">NayaPay</option>
            </select>
            <label for="walletPhoneInput">Wallet Mobile Number</label>
            <input type="text" id="walletPhoneInput" name="walletPhone" value="03001234567" maxlength="15" class="mono" />
          </div>

          <label for="otpInput">3DS / Wallet Test OTP (use 123456)</label>
          <input type="text" id="otpInput" name="otp" value="123456" maxlength="6" class="mono" />

          <div style="display:flex;flex-direction:column;gap:8px;margin-top:16px">
            <button type="submit" name="action" value="approve" class="btn btn-safepay">PAY Rs ${escapeHtml(amountFormattedNum)} &bull; Authorize Demo Payment (${escapeHtml(formatPkr(amountPkr))})</button>
            <button type="submit" name="action" value="fail" class="btn-outline btn-danger" style="width:100%">Simulate Failed Card / Insufficient Funds</button>
            <a href="/pay/cancel?tracker=${escapeHtml(encodeURIComponent(tracker))}" class="btn-outline" style="width:100%">Cancel &amp; Go Back</a>
          </div>
        </form>
      </div>
    </div>

    <div class="ornament-row">
      ${renderRoseOrnamentSvg()}
      <p class="footer-note">Safepay Demo Checkout &bull; ${escapeHtml(shopName)}</p>
    </div>
  </main>
  <script nonce="${escapeHtml(nonce)}">
    (function(){
      var tabCard = document.getElementById("tabCard");
      var tabWallet = document.getElementById("tabWallet");
      var radioCard = document.getElementById("radioDemoCard");
      var radioWallet = document.getElementById("radioDemoWallet");
      var cardFields = document.getElementById("cardFields");
      var walletFields = document.getElementById("walletFields");
      var methodField = document.getElementById("demoMethodField");
      var cardNumInput = document.getElementById("cardNumInput");
      var presetVisa = document.getElementById("presetVisaBtn");
      var presetMc = document.getElementById("presetMcBtn");
      var presetDecline = document.getElementById("presetDeclineBtn");

      function selectCard() {
        if (radioCard) radioCard.checked = true;
        if (tabCard) tabCard.classList.add("selected");
        if (tabWallet) tabWallet.classList.remove("selected");
        if (cardFields) cardFields.classList.remove("hidden");
        if (walletFields) walletFields.classList.add("hidden");
        if (methodField) methodField.value = "card";
      }

      function selectWallet() {
        if (radioWallet) radioWallet.checked = true;
        if (tabWallet) tabWallet.classList.add("selected");
        if (tabCard) tabCard.classList.remove("selected");
        if (walletFields) walletFields.classList.remove("hidden");
        if (cardFields) cardFields.classList.add("hidden");
        if (methodField) methodField.value = "wallet";
      }

      if (tabCard && tabWallet) {
        tabCard.addEventListener("click", selectCard);
        tabWallet.addEventListener("click", selectWallet);
      }
      if (radioCard) radioCard.addEventListener("change", function(){ if (radioCard.checked) selectCard(); });
      if (radioWallet) radioWallet.addEventListener("change", function(){ if (radioWallet.checked) selectWallet(); });

      if (presetVisa && cardNumInput) {
        presetVisa.addEventListener("click", function(){ cardNumInput.value = "4111 1111 1111 1111"; });
      }
      if (presetMc && cardNumInput) {
        presetMc.addEventListener("click", function(){ cardNumInput.value = "5500 0000 0000 0004"; });
      }
      if (presetDecline && cardNumInput) {
        presetDecline.addEventListener("click", function(){ cardNumInput.value = "4000 0000 0000 0002"; });
      }
    })();
  </script>
</body>
</html>`;
}

