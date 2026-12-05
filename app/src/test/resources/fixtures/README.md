# SakhiSafe Payment Evidence Fixtures

All files in this folder are **placeholder fixtures**. Real wallet wording was NOT invented.
Until you paste redacted real notification and SMS text captured from a real Rs. 10 self-transfer,
SakhiSafe uses `GenericHeuristicPaymentParser` (`parserConfidence = LOW`) for every provider.

## How to fill these fixtures
1. Turn on **Settings -> Help improve payment detection** (off by default) inside SakhiSafe.
2. Make a Rs. 10 test transfer between two of your own accounts for each provider.
3. Review the automatically redacted sample in SakhiSafe, tap **Export .txt**, and paste the
   exact lines below the `# PLACEHOLDER` header in the matching `.txt` file.
4. Separate multiple samples in one file with a line containing `---`.
5. Run unit tests (`gradle :app:testDebugUnitTest`). Any file still starting with
   `# STATUS: PLACEHOLDER` is verified as a placeholder without fabricated assertions; once real
   samples are pasted, tests parse them directly.
