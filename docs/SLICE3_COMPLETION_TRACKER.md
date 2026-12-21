# Slice 3 Completion Tracker

Updated: 2026-12-21 17:08 UTC

## Status

Slice 3 is not at 100%. The last denominator-tracked estimate in `PROGRESS.md` is 63% implementation / 44% acceptance gates verified. Additional offline history, cache freshness, and GST report snapshot checks have passed since that estimate; the original denominator has not been redefined.

New test-only parity vectors are present for supplier advance, local stock shrinkage/refused ITC reasons, purchase debit-note intra-state/IGST/non-creditable and partial rounding, commercial credit-note voucher lines, Worker GSTR-1 registered credit-note payload, and saved GST Transaction Register records/page metadata. Party transaction amounts and party-ledger response/history paise now use Worker-safe `Long` values, with input, serialization/rejection, response parsing, formatter, and Room persistence regressions above `Int.MAX_VALUE`. The focused Worker parity set passed 106/106, 0 failures. `party-ledger-http.test.js` passed 35/35 including 2,147,483,648-paise customer-receipt and supplier-on-account vouchers. `debit-note-http.test.js` passed 6/6. Latest Worker full suite: pretests 14/14, main suite 864/865; one offline-sale verification test got 401 instead of 200. Latest Android attempt failed during Gradle native-platform initialization before project configuration; 0 tests ran. Android additions remain unverified and do not change the percentage.

## Latest Verification

- GitHub run `50873902636` on the pushed branch passed `:app:testDebugUnitTest`: **620 tests, 0 failures/errors, 3 skipped**. `:app:assembleRelease`, signer validation, and artifact upload also passed; no release or OTA was published. This supersedes the earlier local Gradle native-library initialization failures and the failed run on the plain-JUnit `org.json` test.
- Worker `npm run test:unit` passed **866/866**; focused Worker parity tests passed **106/106**, `party-ledger-http.test.js` **35/35**, and `debit-note-http.test.js` **6/6**. Android lint run `50876013627` was cancelled after 45 minutes with `:app:lintDebug` still active; lint remains unverified.
- The last denominator-tracked estimate remains 63% implementation / 44% acceptance gates verified pending a gate-by-gate reconciliation. No new percentage is claimed by test totals alone; the CA GRN/ITC gates remain held on unsigned draft answers.

## Policy decisions still needed

CA-ready questions and response fields are in [`CA_COMPLIANCE_QUESTIONS_SLICE3.md`](CA_COMPLIANCE_QUESTIONS_SLICE3.md).

1. **GRN cost and invoice variance:** the uploaded answer draft proposes cost-source precedence, an invoice-variance split between remaining FIFO stock and sold quantity, landed-cost allocation, and a zero default match tolerance. It still marks business-specific allocation defaults, tolerance values, and materiality as CA/owner questions. Do not implement GRN or variance posting before the signing CA confirms.
2. **Damage/loss ITC:** the draft proposes claim-status evidence, per-component partial reversal and reason-code classifications. It still marks disputed-claim handling, capital-goods method, insurance recognition, legacy-stock default, and normal wastage as CA questions. Do not implement damage/loss reversal posting before the signing CA confirms.
3. **Draft status:** `docs/CA_COMPLIANCE_ANSWERS_SLICE3.md` explicitly says it is a researched draft for CA review and signature, with CA name/date blank and no approval for schema/API/posting changes. Treat explicit text as draft policy input only; retain all `[CA TO CONFIRM]` gates. Credit-note and service-advance answers are separately marked related/future scope and are not current Slice 3 blockers.

The draft answer file does not remove the signature and evidence gate described above. D1 purchase lines retain original GST components and returnable tax balances, purchases snapshot whether input tax was creditable, and FIFO lots link to purchase lines. The backend does not record whether eligible ITC was actually claimed in a return, and opening/legacy stock may have no purchase-line link; Android's offline lot snapshot also lacks this attribution. Stored invoice tax alone cannot prove a claim to reverse. The answer draft itself marks the disputed-status choice, capital-goods method, insurance recovery recognition, legacy default, normal wastage, and business tolerance values for CA confirmation.

## Time tracking

- Exact start time for the 100% completion goal was not captured. Earliest related board work record: 2026-12-21 09:13 UTC.
- At this update, 2 hours 58 minutes 03 seconds have elapsed since that earliest record. This is elapsed work time, not time to completion.
- Cross-platform exact-line parity is now verified for customer on-account receipts, cash expenses, and bank Other Income. Focused Android class results: 7/7, 4/4, and 3/3; Worker receipt and expense/Other Income suites: 34/34 and 17/17. These do not extend nightly calculation replay beyond sales.
- The final Android unit suite after these changes passed 608 tests, 0 failures, 0 errors, and 3 skipped.
- 100% completion timestamp: not reached.
- Total time to 100%: unavailable until the remaining policy decisions and their acceptance gates are complete.
