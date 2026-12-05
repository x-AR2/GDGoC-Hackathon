# SakhiSafe Matcher Scenario Files

This directory contains deterministic JSON test scenarios replayed on every JVM test run and GitHub Actions CI build by `ScenarioReplayTest` against the production `PaymentEvidenceMatcher`, `SmsSenderPolicy`, and `EvidenceSnapshot` / `OrderSnapshot` pipeline.

## JSON Schema

```json
{
  "name": "Human-readable scenario title",
  "description": "What this scenario verifies",
  "evaluationMode": "MATCHER | RECEIPT_CROSS_CHECK",
  "nowMs": 1700003600000,
  "gracePeriodMs": 7200000,
  "orders": [
    {
      "id": "ord_1",
      "customerName": "Ayesha Khan",
      "customerPhone": "03001234567",
      "orderRef": "SK-1001",
      "totalAmount": 2500,
      "paidAmount": 0,
      "status": "PENDING",
      "createdAtMs": 1700000000000,
      "expiresAtMs": 1700086400000,
      "isSynthetic": true
    }
  ],
  "existingEvidence": [],
  "events": [
    {
      "id": "ev_1",
      "source": "NOTIFICATION | SMS | RECEIPT",
      "strength": "STRONG | MEDIUM | WEAK",
      "provider": "EasyPaisa",
      "amountPkr": 2500,
      "senderName": "Ayesha Khan",
      "senderPhoneMasked": "0300***4567",
      "senderPhoneRaw": "",
      "smsSender": "3737",
      "transactionId": "EP11223344",
      "receivedAtMs": 1700003500000,
      "parserConfidence": "HIGH | LOW",
      "extractedOrderRef": "",
      "isSynthetic": true,
      "rawBody": "Optional SMS body for SmsSenderPolicy check"
    }
  ],
  "expected": {
    "dedupeAction": "NEW | UPGRADE_MERGE | DUPLICATE_IGNORED",
    "outcome": "MATCHED | AMBIGUOUS | PARTIAL | OVERPAID | NO_MATCH | DUPLICATE | RED_FLAG",
    "trustLevel": "VERIFIED | UNCONFIRMED | RED_FLAG",
    "matchedOrderId": "ord_1",
    "candidateCount": 1,
    "shortfallAfterPkr": 0,
    "overpaidDiffPkr": 0,
    "shouldUpgradeToScamAlert": false,
    "triggerFakeAlert": false
  }
}
```

Notes:
- All fields under `expected` are verified; optional fields omit checks when omitted or default to the standard values above.
- `events` are replayed in order. When multiple events are present (for example SMS followed by Notification in `07_sms_and_notification_merge.json`), each step updates the in-memory evidence store using `PaymentEvidenceMatcher.deduplicateAndMerge(...)`, and the final merged/active event is evaluated against `orders`.
- Do not include em-dashes or en-dashes in scenario files.
