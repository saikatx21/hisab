# Phase 4 E-invoice / IRN Contract — Design Checkpoint

**Status:** PROPOSED — NOT IMPLEMENTED

**Phase:** 4
**Spec:** §3.3 (sales cycle), §5 (hybrid invoices), §7 (tax/compliance
reports), §8 (API-first, permissions, audit)
**Branch:** `feat/p4-einvoice-contract`
**Baseline:** `cd worker && npm run test:unit` = **401/401** on the parent
Phase 3 branch.

## 1. Purpose

This document defines the decisions and boundaries required before Hisab can
store or display real e-invoice/IRN data. It is a design proposal, not an API
or legal determination. It deliberately does not select an IRP/GSP/ASP, state
an applicability threshold, generate an IRN, reconstruct a signed QR payload,
or post a journal entry.

The current frontend checkpoint is only a truthful locked row in **Books → GST
reporting → E-invoice / IRN register**. That row is complete and cloud Android
verification passed in commit `90df9fd`. This document is the next safe step:
make the provider, compliance, data, and permission decisions explicit before
building a data-bearing register.

## 2. Non-negotiable boundaries

- **Ledger first:** e-invoice submission is evidence about an already-posted
  document. It must never create a sale, service invoice, receipt, or ledger
  balance by itself.
- **No client-side compliance decision:** Android must not decide whether a
  document is exempt, required, rejected, cancelled, or e-way eligible from
  amount, service type, customer type, or GSTIN alone.
- **Date-effective configuration:** applicability, provider, schema version,
  and entity/GSTIN settings must be effective-dated. No threshold or tax rule
  may be hardcoded in Worker or Android code.
- **Server-side permissions:** the compiled till token has no compliance
  permission. IRNs, signed QR data, customer GSTINs, provider errors, and
  e-way linkage must not be exposed through the till credential by assumption.
- **Idempotent retries:** submit, status refresh, and cancellation operations
  need stable idempotency/fingerprint evidence so a timeout cannot duplicate a
  provider request or overwrite an accepted result.
- **Immutable evidence:** accepted provider responses are append-only evidence.
  A correction creates a new attempt/event or a reversal/superseding document;
  it does not edit the original accepted record.
- **Secret isolation:** provider credentials belong in Worker bindings/secrets,
  never in Android, migrations, logs, reports, or committed examples.
- **QR distinction:** a signed e-invoice QR payload is not a UPI payment URI.
  The Android client must display only provider-returned signed data or a
  provider-returned image after the contract defines its representation.

## 3. Scope proposal for the first data-bearing slice

The first implementation should be a **read-only compliance register plus
server-controlled submission evidence**, limited to documents that already exist
and are already posted:

1. Ordinary product sales invoices.
2. Hybrid invoices whose goods and service lines are already represented by the
   existing sale document.
3. Service invoices only if the provider contract explicitly supports them and
   the existing service-invoice evidence is sufficient.
4. A read-only register of attempts, accepted IRNs, acknowledgement evidence,
   provider status, and cancellation/supersession events.

Out of scope until separately approved:

- Creating or editing source invoices from the compliance screen.
- Client-side IRN generation or signed-QR reconstruction.
- E-way bill creation or transport-rule decisions.
- Automatic threshold decisions without date-effective configuration.
- Provider credential entry inside the Android app.
- Automatic retries that can submit money-related documents without an
  operator-confirmed policy.
- Production provider calls, migrations, or deployment.

## 4. Proposed internal evidence model

These are proposed fields for review only. They are not a migration and must
not be treated as the provider's schema.

### 4.1 E-invoice document header

Candidate record: `e_invoice_documents`.

| Field | Purpose | Constraint / source |
|---|---|---|
| `id` | Internal immutable identifier | Positive integer or UUID; final choice follows repository convention |
| `company_id` | Tenant boundary | Server-derived; never accepted from the client |
| `gstin_id` | Issuing GSTIN/entity boundary | Server-derived/effective-dated configuration |
| `source_type` | Source document family | Candidate values: `sale`, `service_invoice`; CA/provider scope required |
| `source_ref` | Source document reference | Unique per company and source type |
| `document_number` | Number sent to provider | Frozen snapshot from the posted source document |
| `document_date` | Date sent to provider | Frozen source date; not current date |
| `applicability_snapshot` | Why the attempt was required/allowed | Provider/config version and effective date; never a guessed threshold |
| `canonical_request_hash` | Exact request evidence | Hash of canonicalized provider payload; no secret material |
| `current_status` | Register display state | Server/provider mapping only; not client-inferred |
| `created_at` / `updated_at` | Audit timestamps | Server timestamps |

### 4.2 Attempt and response evidence

Candidate record: `e_invoice_attempts`.

| Field | Purpose |
|---|---|
| `document_id` | Links an attempt to one immutable source document |
| `idempotency_key` | Stable retry key for the logical submission |
| `attempt_no` | Monotonic local attempt evidence |
| `provider_code` / `provider_schema_version` | Provider and payload version snapshot |
| `provider_request_id` | Correlation value returned or assigned by the provider |
| `request_hash` | Prevents changed-body reuse of the same idempotency key |
| `http_status` | Transport evidence, if available |
| `provider_status_code` | Provider response code, kept as evidence |
| `provider_message` | Sanitized operator-facing message; secrets and GST payloads excluded |
| `irn` | Nullable provider IRN, unique when present |
| `ack_number` / `ack_date` | Nullable acknowledgement evidence |
| `signed_qr_payload` or secure reference | Only after storage/retention approval; never logs raw payload |
| `raw_response_reference` | Encrypted/object-storage reference if retention is approved |
| `retryable` | Server decision based on provider contract, not client guess |
| `created_at` | Append-only attempt timestamp |

The raw provider response should not be placed in ordinary logs or returned to
the Android client by default. If retention is legally and operationally
approved, it needs encrypted storage, access control, retention, and deletion
policy. The ordinary register should return a redacted projection.

### 4.3 Event history

Candidate record: `e_invoice_events`.

It should append status transitions and operator actions rather than editing
accepted evidence. Candidate event types include `submitted`, `accepted`,
`rejected`, `status_refreshed`, `cancel_requested`, `cancelled`, `superseded`,
and `manual_review_required`. These names are implementation candidates, not
provider/legal terminology; the final mapping needs provider and CA review.

## 5. Proposed server contract

The route names below are candidates for review, not active routes:

### Read routes

- `GET /compliance/e-invoices` — paginated, company/GSTIN-scoped register;
  filters should include source type, document date range, and server status.
- `GET /compliance/e-invoices/:id` — redacted detail plus append-only event
  history and provider correlation evidence.
- `GET /compliance/e-invoices/:id/qr` — only if the approved contract permits
  returning signed QR data/image to this role; must never generate a QR.

### Controlled action routes

- `POST /compliance/e-invoices/:id/submit` — only after source-document and
  applicability gates pass; requires an idempotency key and audit actor.
- `POST /compliance/e-invoices/:id/status-refresh` — provider status lookup,
  with rate limits and an idempotency/correlation policy.
- `POST /compliance/e-invoices/:id/cancel` — only after the provider and CA
  cancellation lifecycle is confirmed; must not edit the original event.

Candidate permissions:

- `compliance.read` — register and redacted details.
- `compliance.submit` — submit an already-posted eligible document.
- `compliance.cancel` — request provider cancellation where permitted.
- `compliance.configure` — provider/entity configuration; owner/admin only.

These permissions must be enforced by Worker authentication. A role or
permission sent by Android is never trusted. The existing legacy till token
does not carry these permissions.

### Response rules

The server must distinguish these outcomes; Android must not collapse them into
an empty register:

- `200` — valid data or accepted action result.
- `400` — malformed request or invalid state transition.
- `401` — missing/invalid credential.
- `403` — valid session without the required compliance permission.
- `404` — unknown company-scoped record; must not leak another tenant's record.
- `409` — idempotency conflict, duplicate logical submission, or invalid source
  state.
- `422` — provider/schema validation failure, if the contract uses this class.
- `429` — provider or server rate limit; retry policy must be explicit.
- `502/503` — provider unavailable or integration not configured; not success.

## 6. Provider adapter boundary

The Worker should own a provider-neutral adapter rather than placing provider
payload construction in `index.js` or Android. The adapter contract should be
reviewed and tested with a fake provider before real credentials are connected.

Candidate operations:

```text
validateSource(document, effectiveConfig)
buildRequest(document, effectiveConfig)
submit(request, idempotencyKey)
getStatus(providerReference)
cancel(providerReference, reason)
mapResponse(providerResponse)
```

The adapter must return structured results containing transport outcome,
provider reference, provider status, IRN/ack evidence when supplied, retry
classification, and a redacted operator message. It must never return a
fabricated IRN or treat an HTTP 200 with an invalid provider body as accepted.

Provider credentials, endpoint URLs, certificates, schema versions, and
timeouts belong in server configuration/secrets. The Android app receives only
the approved redacted projection.

## 7. Date-effective applicability and entity configuration

The final implementation needs a reviewed configuration model, separate from
the provider response tables. Candidate configuration concerns:

- issuing GSTIN/entity and effective date;
- provider and provider schema version;
- applicability decision or configured rule set;
- document types in scope;
- effective start/end dates;
- exemption/override reason and approving actor;
- sandbox versus production environment;
- submission and cancellation policy;
- retention and QR-data handling policy.

The configuration must be selected using the source document date and issuing
GSTIN, not today's settings. If no applicable configuration exists, the server
must return an explicit `integration_not_configured` or equivalent state. It
must not silently label the document exempt or compliant.

No numeric turnover or value threshold is recorded in this proposal. A CA and
the owner must provide the effective-dated rule source before configuration or
tests encode it.

## 8. Android register contract

Once the Worker contract is approved, Android should add a separate
read-only `EInvoiceApi` and typed DTOs rather than extending the sales/till
client. The UI should reuse `FragmentPageBinding` and `Sections`.

Required UI states:

1. Not configured — no provider/entity configuration is available.
2. Loading — no stale result is presented as current without an explicit stale
   label.
3. Empty — the server returned zero records; this does not mean documents were
   exempt from e-invoicing.
4. Success — display only fields in the approved response contract.
5. Unauthorized — secure sign-in is required.
6. Forbidden — the current role lacks `compliance.read`.
7. Integration unavailable — provider or route is not enabled; this is not an
   empty register.
8. Network/server failure — preserve the last result only if clearly labelled
   stale and offer retry.
9. Malformed response — show an integration error, never an empty success.
10. Missing QR/IRN — display the provider/server state; never synthesize one.

The existing app-wide `FLAG_SECURE` boundary is appropriate for this screen,
but it does not replace server authorization or retention controls.

## 9. Required decisions before implementation

The following are blocking decisions, not assumptions:

1. Which IRP/GSP/ASP provider and sandbox will be used?
2. Which source documents are in scope: goods, hybrid, service, exports, SEZ,
   credit notes, debit notes, or a subset?
3. What exact provider schema/version and authentication method are required?
4. What server fields represent IRN, acknowledgement number/date, signed QR,
   cancellation, rejection, and supersession?
5. Which GSTIN/entity/branch owns each provider configuration?
6. What effective-dated applicability rule and CA-approved source should be
   stored? No threshold is known here.
7. Which roles may read, submit, cancel, configure, and download QR evidence?
8. May signed QR/raw provider responses be cached? If yes, what encryption,
   retention, export, and deletion policy applies?
9. What provider retry, rate-limit, timeout, and idempotency rules apply?
10. What is the approved cancellation/amendment policy after an accepted IRN?

## 10. Implementation sequence after decisions

1. Record the provider/CA decisions and add redacted fixtures; no secrets.
2. Add an additive migration for effective-dated configuration and append-only
   evidence, after schema approval.
3. Add pure canonicalization, fingerprint, response-mapping, and status-policy
   tests first.
4. Add a fake provider adapter and Worker read/action contract tests covering
   tenant isolation, permission boundaries, duplicate idempotency, provider
   rejection, timeout, malformed success, cancellation, and audit evidence.
5. Add the real provider adapter behind configuration; run sandbox checks only
   with owner-approved credentials and never in unit-test fixtures.
6. Add the Android read-only register and cloud-build/manual-device checks.
7. Add controlled submission/cancellation actions only after the CA/provider
   lifecycle is approved and the server tests prove no duplicate posting.

## 11. Explicitly not done by this checkpoint

- No database migration.
- No Worker e-invoice route.
- No provider integration or credentials.
- No IRN, signed QR, or e-way bill generation.
- No applicability threshold or exemption rule.
- No new ledger entry or source-document mutation.
- No claim that any document is compliant, exempt, submitted, accepted, or
  cancelled.
