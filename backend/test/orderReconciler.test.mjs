import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  buildConfirmedOrderInvoiceText,
  buildPaymentLink,
  computeCheckCode,
  detectDeterministicCatalogueOrder,
  fuzzyMatchCatalogProduct,
  generateOrderRef,
  matchCatalogProduct,
  parseCustomerOrderMessage,
  reconcileOrderAgainstCatalogue,
  sortCatalogueDeterministically,
} from "../src/orderReconciler.js";

describe("orderReconciler shared module", () => {
  const catalogue = [
    { id: "p1", name: "Pink Embroidered Lawn Suit", pricePkr: 3500, available: true },
    { id: "p2", name: "Chiffon Dupatta", pricePkr: 1200, available: true },
    { id: "p3", name: "Sold Out Velvet Shawl", pricePkr: 5000, available: false },
  ];

  it("ignores customer or AI manipulated prices and calculates exact catalog totals in code", () => {
    const result = reconcileOrderAgainstCatalogue({
      orderedItems: [
        { productName: "Pink Embroidered Lawn Suit", quantity: 2, pricePkr: 1 },
        { productName: "Chiffon Dupatta", quantity: 1, pricePkr: 0 },
        { productName: "Sold Out Velvet Shawl", quantity: 1 },
      ],
      rawSummary: "2x Pink Embroidered Lawn Suit, 1x Chiffon Dupatta",
      catalogue,
    });

    assert.ok(result);
    assert.equal(result.totalAmountPkr, 8200);
    assert.equal(result.itemsSummary, "2x Pink Embroidered Lawn Suit, 1x Chiffon Dupatta");
    assert.equal(result.verifiedItems.length, 2);
  });

  it("matches substring names when customer writes shorthand and clamps absurd quantities", () => {
    const matched = matchCatalogProduct("lawn suit", catalogue);
    assert.equal(matched?.id, "p1");

    const result = reconcileOrderAgainstCatalogue({
      orderedItems: [{ productName: "lawn suit", quantity: 999 }],
      catalogue,
    });
    assert.equal(result.totalAmountPkr, 3500 * 50);
  });

  it("computes deterministic 4-char SHA-256 check codes matching PaymentQrGenerator", async () => {
    const code1 = await computeCheckCode("SK-7K4M9P", 3500, "0300-1234567");
    const code2 = await computeCheckCode("sk-7k4m9p", 3500, "03001234567");
    assert.equal(code1, code2);
    assert.match(code1, /^[0-9A-F]{4}$/);
  });

  it("builds bounded wa.me payment link and sanitized text-only invoice", async () => {
    const ref = generateOrderRef();
    assert.match(ref, /^SK-[A-Z2-9]{6}$/);

    const shopProfile = {
      shopName: "Ayesha Boutique",
      whatsappNumber: "03001234567",
      paymentMethod: "EASYPAISA",
      accountTitle: "Ayesha Bibi",
      accountNumber: "03001234567",
      allowedEmojis: "",
    };
    const checkCode = await computeCheckCode(ref, 3500, shopProfile.accountNumber);
    const link = buildPaymentLink({
      shopProfile,
      orderRef: ref,
      amountPkr: 3500,
      itemSummary: "1x Pink Embroidered Lawn Suit",
      checkCode,
    });
    assert.ok(link.startsWith("https://wa.me/923001234567?text="));
    assert.ok(link.length <= 295);

    const invoice = buildConfirmedOrderInvoiceText({
      introReply: "Ji zaroor \u2014 order ready 🚀",
      shopProfile,
      orderRef: ref,
      checkCode,
      itemsSummary: "1x Pink Embroidered Lawn Suit",
      totalAmountPkr: 3500,
      paymentLink: link,
    });
    assert.ok(!invoice.includes("\u2014"));
    assert.ok(!invoice.includes("\u2013"));
    assert.ok(!invoice.includes("🚀"));
    assert.ok(invoice.includes(ref));
    assert.ok(invoice.includes(checkCode));
    assert.ok(invoice.includes("03001234567"));
  });

  it("detects deterministic order confirmations directly and via recent chat history while ignoring cancellations", async () => {
    const { detectDeterministicCatalogueOrder } = await import("../src/orderReconciler.js");

    const direct = detectDeterministicCatalogueOrder({
      text: "Yes, confirm 2x Pink Embroidered Lawn Suit please",
      catalogue,
    });
    assert.ok(direct);
    assert.equal(direct.itemsSummary, "2x Pink Embroidered Lawn Suit");
    assert.equal(direct.totalAmountPkr, 7000);

    const fromHistory = detectDeterministicCatalogueOrder({
      text: "Haan confirm kar dein",
      history: [
        { fromCustomer: true, text: "I want 2 Chiffon Dupatta" },
        { fromCustomer: false, text: "2x Chiffon Dupatta is Rs. 2400. Reply Confirm to book." },
      ],
      catalogue,
    });
    assert.ok(fromHistory);
    assert.equal(fromHistory.itemsSummary, "2x Chiffon Dupatta");
    assert.equal(fromHistory.totalAmountPkr, 2400);

    const cancelled = detectDeterministicCatalogueOrder({
      text: "Cancel, nahi chahiye Pink Embroidered Lawn Suit",
      catalogue,
    });
    assert.equal(cancelled, null);

    const shorthand = matchCatalogProduct("pink suit", catalogue);
    assert.equal(shorthand?.id, "p1");
  });

  it("parses English, Roman Urdu, comma quantities, typos, ambiguities, and never books assistant catalogue dumps", () => {
    const noobCat = [
      { id: "n3", name: "Large Noob", pricePkr: 1000, available: true },
      { id: "n1", name: "Small Noob", pricePkr: 100, available: true },
      { id: "n2", name: "Big Noob", pricePkr: 500, available: true },
    ];

    const sorted = sortCatalogueDeterministically(noobCat);
    assert.deepEqual(sorted.map((i) => i.name), ["Small Noob", "Big Noob", "Large Noob"]);

    const p1 = parseCustomerOrderMessage("Order 2 small noob", noobCat);
    assert.equal(p1.intent, "order");
    assert.equal(p1.items.length, 1);
    assert.equal(p1.items[0].productName, "Small Noob");
    assert.equal(p1.items[0].quantity, 2);

    const p2 = parseCustomerOrderMessage("Small noob, 2", noobCat);
    assert.equal(p2.intent, "order");
    assert.equal(p2.items[0].productName, "Small Noob");
    assert.equal(p2.items[0].quantity, 2);

    const p3 = parseCustomerOrderMessage("2x small", noobCat);
    assert.equal(p3.intent, "order");
    assert.equal(p3.items[0].productName, "Small Noob");
    assert.equal(p3.items[0].quantity, 2);

    const p4 = parseCustomerOrderMessage("do small noob dena", noobCat);
    assert.equal(p4.intent, "order");
    assert.equal(p4.items[0].productName, "Small Noob");
    assert.equal(p4.items[0].quantity, 2);

    const p5 = parseCustomerOrderMessage("mujhe 3 big noob chahiye", noobCat);
    assert.equal(p5.intent, "order");
    assert.equal(p5.items[0].productName, "Big Noob");
    assert.equal(p5.items[0].quantity, 3);

    const typo = fuzzyMatchCatalogProduct("smol noob", noobCat);
    assert.equal(typo.status, "matched");
    assert.equal(typo.item.name, "Small Noob");

    const ambig = fuzzyMatchCatalogProduct("noob", noobCat);
    assert.equal(ambig.status, "ambiguous");
    assert.equal(ambig.candidates.length, 3);

    const q = parseCustomerOrderMessage("Do you have big noob?", noobCat);
    assert.equal(q.intent, "question");
    assert.equal(q.items[0].productName, "Big Noob");
    assert.equal(q.items[0].qtySpecified, false);

    const comp = parseCustomerOrderMessage("This order is incorrect, I ordered 2 small noob", noobCat);
    assert.equal(comp.intent, "complaint");
    assert.equal(comp.items[0].productName, "Small Noob");
    assert.equal(comp.items[0].quantity, 2);

    // Confirm after an assistant catalogue dump MUST NOT book the catalogue dump!
    const afterDump = detectDeterministicCatalogueOrder({
      text: "Confirm",
      history: [
        {
          fromCustomer: false,
          text: "Here is what is currently available:\n- Big Noob: Rs. 500 PKR\n- Large Noob: Rs. 1000 PKR\n- Small Noob: Rs. 100 PKR",
        },
      ],
      catalogue: noobCat,
    });
    assert.equal(afterDump, null);
  });
});
