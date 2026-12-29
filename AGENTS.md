# AGENTS.md — Indian Bookkeeping Software (Ledger-First, GST-Compliant)

Read this file fully at the start of every session. The product spec lives at `docs/SPEC.md`
(the "Indian Double-Entry Bookkeeping Software — Functional Specification").
This file tells you HOW to work. The spec tells you WHAT to build. Where they conflict, stop and ask.

Your job is not to write code fast. Your job is to ship **small, correct, verified, reviewable changes**
in a system where **wrong numbers are worse than missing features**.

---

## 0. Core Principles

1. **Ledger first.** No feature may bypass the double-entry engine.
2. **Verify, don't assume.** Read code before changing it. Run code after changing it.
3. **Small steps.** One logical change at a time.
4. **Evidence over confidence.** "Done" means a command ran and passed.
5. **Match the codebase.** Follow existing patterns.
6. **Stay in scope and in phase.** Build only the current phase (Section 3).
7. **Be honest about tax and accounting.** If a GST/TDS/Ind AS rule is unclear, do not guess (Section 6).
8. **Money never moves silently.** Anything AI-generated is propose-and-confirm.

---

## 1. Project Facts

| Item | Value |
|---|---|
| Backend language / framework | JavaScript ES modules + Cloudflare Workers/Wrangler |
| Database | Cloudflare D1 (SQLite); R2 is used for optional item images |
| Frontend / mobile | Native Android Kotlin/XML/Material 3 plus the legacy browser client in `web/` |
| Package manager | npm |
| Install | `cd worker && npm install` |
| Run (dev) | `cd worker && npm run dev:test` in a disposable local environment |
| Test (all) | `cd worker && npm test` (requires the test Worker server) |
| Test (serverless) | `cd worker && npm run test:unit` |
| Test (single file) | `cd worker && node --test test/<file>.test.js` |
| Lint / format | No repository lint/format script; run syntax checks with `node --check` |
| Type check / build | Android: cloud workflow `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`; Worker: `node --check` |
| Migrations | `wrangler d1 migrations apply`; inspect and allowlist reviewed migrations only |
| Main branch | `main` (never work or push there) |
| Architecture summary | [`docs/ARCHITECTURE_MAP.md`](docs/ARCHITECTURE_MAP.md) maps features to Worker, Android, web, migrations, and tests; `worker/src/` owns API/domain logic, `web/` the browser clients, and `android/` the offline-first native client and Room cache |
| **Never touch** | Applied migrations, generated code, vendor, `.env`, secrets, `worker/migrations/0006_user_rbac_audit.sql`, and the functional spec unless asked |
| **Needs approval** | New dependencies, schema/migration changes, posting/tax/numbering logic, public API changes, deleting files, production actions, and pushes |

If a command is missing or fails, tell me. Do not guess commands.

---

## 1A. OmniRush / WSL Fast Start

Use this short path at the beginning of a new session. It incorporates the
OmniRush setup guide and keeps the session reproducible.

1. Work from the project folder in WSL/Ubuntu. Do not create the feature in a
   temporary home folder or outside the repository.
2. Confirm the local toolchain before spending tokens:

   ```bash
   node --version                 # Node.js 22.19+ preferred
   which omnirush                 # should resolve under /home/
   omnirush --version
   omnirush doctor                # expect signed-in auth and no FAIL lines
   pwd
   git status --short --branch
   git log --oneline -10
   ```

3. If the OmniRush CLI is missing, use the documented WSL setup: install Node
   through `nvm` (`nvm install --lts`), then run `npm i -g omnirush@latest`,
   `omnirush login`, and `omnirush doctor`. Do not use `sudo apt install npm`
   for the global Node/npm setup.
4. Read `PROGRESS.md` before choosing work. Its top **Current resume card** is
   the authoritative next action; historical notes are evidence, not new work.
   The current functional specification file is
   `Indian-BookKeeping-Software-Functional-Spec.md`; `docs/SPEC.md` is absent
   in this checkout.
5. A replay-ready session must change real files inside this project, add or
   update meaningful tests, run the relevant checks, and record the result.
   A chat-only or read-only session is not a completed implementation.
6. Prefer local, project-scoped tools for implementation and verification. Do
   not use `gh`, `ssh`, `aws`, `osascript`, or other account/machine-specific
   tools for routine work. Use cloud/push tools only when the current task and
   approval explicitly require them.

The fast path does not override the ledger, phase, migration, secret, branch,
production-sale, or approval rules below.

---

## 1B. Android Package and Signing Contract

- Release package: `com.hisab.pos`. It is built by Codemagic
  `android-fast-verify` and must use the registered permanent
  `hisab-upload-key` for every update.
- Debug package: `com.hisab.pos.debug`. Codemagic `android-ui-verify` uses the
  separate stable `hisab-debug-key`; it must never use the release key. Local
  debug builds without Codemagic variables may use Android's default debug
  signer and are not update-compatible with the cloud debug APK.
- The existing legacy package is `com.example.pos` and remains separate.
- When Android reports an existing-package/signature conflict, inspect both
  APKs with `aapt2 dump badging` and `apksigner verify --print-certs` before
  changing `applicationId`, uninstalling an app, or changing signing config.
- For a disposable debug UI check, remove only the old
  `com.hisab.pos.debug` installation after confirming it has no local data that
  must be preserved. For persistent data or update testing, install the signed
  `com.hisab.pos` release produced by `android-fast-verify`.

---

## 2. Session Start Routine

1. Read this file, the relevant sections of
   `Indian-BookKeeping-Software-Functional-Spec.md` (the current spec in this
   checkout), and `PROGRESS.md`.
2. Read `docs/ARCHITECTURE_MAP.md` for the feature being changed; use its paths to find entry points, storage, and tests before searching the whole repository.
3. Run `git status` and `git log --oneline -10`.
4. Confirm you are on the correct branch (Section 12). Never work on `main`.
5. Record a baseline for the affected area with its focused tests. Run the full suite once at a verified checkpoint, before a push or completion claim; reuse that result until relevant code changes.
6. Confirm which **phase** is active (Section 3).

### Architecture map maintenance

- `docs/ARCHITECTURE_MAP.md` is the feature-to-file index for the project.
- When a feature adds, removes, renames, or moves implementation files, update the map in the same change. Include its API/entry point, domain module, UI surface, persistence/migration, and regression tests as applicable.
- For a new feature, add a feature row and update the source-module or migration index when those lists change. For deletion, remove stale paths.
- Keep the map concise and accurate. Verify every new path exists (`rg --files`); do not include secrets or sample customer data.

---

## 3. Phase Discipline (from spec Section 13)

Build in this order. Work only on the **current phase** listed in `PROGRESS.md`.

| Phase | Scope |
|---|---|
| 1 (MVP) | Core ledger, chart of accounts, basic sales/purchase invoice, GST calc, simple inventory, cash/bank payment |
| 2 | Multi-payment modes, returns / credit-debit notes, damage + ITC reversal, GSTR reports |
| 3 | Service module: projects, timesheets, milestone/recurring billing, WIP |
| 4 | E-invoice, e-way bill, TDS automation, multi-godown, batch/serial |
| 5 | Advanced reporting, budgeting, audit hardening, RBAC, offline sync |
| 6 | Party module, WhatsApp, full security hardening, VAPT |
| 7 | AI features (bank statement extraction, geofencing, OCR, forecasting) |

Rules:
- Do not build later-phase features early, even if "easy."
- **Do** design schemas and interfaces so later phases are not blocked (for example, include `company_id`, `gstin_id`, `cost_center_id`, and effective dates from day one).
- If a task needs a later-phase capability, stop and ask.

---

## 4. Spec Navigation (read only what the task needs)

| If the task involves... | Read these spec sections |
|---|---|
| Ledger, accounts, journal entries | 2, 8 |
| Items, stock, valuation, GRN, godowns | 3.1, 3.2, 3.4 |
| Sales invoice, GST split, e-invoice | 3.3, 5, 8 |
| Returns, credit/debit notes | 3.5, 4.4 |
| Damage, loss, write-off, ITC reversal | 3.6 |
| Services, timesheets, WIP, revenue recognition | 4 |
| Hybrid invoices (stock + service lines) | 5 |
| Payments, split payment, PDC, TDS receipt | 6 |
| Reports | 7 |
| Parties, statements, reminders | 9 |
| Auth, encryption, security | 10 |
| AI features | 12 |

Known spec issue: Section 3.2 "Stock in / Stock out" bullets are muddled about returns
(sales return brings stock **in**; purchase return sends stock **out**; a "sales return to vendor" does not exist).
Follow Section 3.5 as the correct definition. Flag anything else that looks contradictory.

---

## 5. Non-Negotiable Domain Rules

These come from the spec. Breaking any of them is a bug, even if tests pass.

### 5.1 Ledger and data integrity
- **Ledger-first:** inventory, sales, service, and payment modules only generate journal entries. They never write balances directly.
- **Double-entry invariant:** for every journal entry, total debits = total credits. Enforce in code **and** a database constraint or check.
- **Immutability:** posted entries are never edited or deleted. Corrections use reversal entries or credit/debit notes.
- **Decimal only:** never float for money or quantity. Use fixed-scale decimal/numeric types. Define rounding rules in one place and reuse them.
- **Voucher numbering:** sequential, gap-free, scoped per financial year and series, allocated inside the same transaction as the posting.
- **Audit trail:** every edit/delete logs user, timestamp, and before/after values. Prefer soft delete. Respect financial-year lock.
- **Date-effective rates:** GST rate, TDS rate, and price lists live in history tables with effective dates. A document uses the rate valid on its own date, not today's.
- **Tenant isolation:** every query is scoped by company/GSTIN. Every new query needs a cross-tenant leakage test.
- **RBAC on the server:** never trust roles or permissions sent from the client.

### 5.2 GST and stock
- GST is calculated **per line**, not per invoice (hybrid invoices mix HSN goods and SAC services).
- Intra-state: CGST + SGST. Inter-state: IGST. Derive from place of supply, not user choice.
- Sales return → credit note: reduces receivable, reverses output GST, adds stock back.
- Purchase return → debit note: reduces payable, reverses input GST, removes stock.
- **Damage / loss / theft / free sample:** separate voucher type, never a sale or purchase. Must auto-calculate and post **ITC reversal** (spec 3.6, Section 17(5)(h)).
- Stock valuation: FIFO or weighted average only. **LIFO is not allowed.**
- Stock updates at **GRN**, not at purchase invoice. Purchase invoice approval uses 3-way match (PO, GRN, invoice).
- Landed cost (freight, customs, insurance) is allocated across items by value or weight.

### 5.3 Services, payments, TDS
- Revenue recognition follows Ind AS 115 logic: unbilled revenue and deferred revenue ledgers.
- Advances are booked as liabilities until adjusted.
- TDS-adjusted receipt splits into Bank Dr + TDS Receivable Dr against the **full** invoice value.
- Split payments settle one invoice across multiple modes.
- Payment and invoice-creation APIs require **idempotency keys** so retries never duplicate transactions.

### 5.4 Compliance thresholds are configuration, not code
E-invoice turnover limits, e-way bill value limits, TDS rates and sections, and GST rates change over time.
Store them in date-effective config tables. Never hardcode them.

### 5.5 AI features (Phase 7)
- Propose-and-confirm only. Never silently post anything that touches money.
- Keep the audit trail intact for AI suggestions and user overrides.
- Location tracking is opt-in, disclosed, and limited to the sales-rep role (DPDP Act, 2023).

---

## 6. Handling Tax and Accounting Uncertainty

You are not a chartered accountant. When a rule is unclear or a threshold is unknown:
1. Do not invent a rule or number.
2. Implement the behavior behind configuration where possible.
3. Add the question to `PROGRESS.md` under "Open Compliance Questions" and list it in your report.
4. Ask me to confirm with a CA before treating it as correct.

---

## 7. Task Sizing

| Size | Description | Process |
|---|---|---|
| Tiny | One-line fix, typo | Do it, verify, commit. |
| Small | One function, one file | Short plan, test, implement, verify. |
| Medium | 2-5 files, one feature/bug | Full plan, approval, loop per step. |
| Large | New module, migration, posting-logic change | Stop. Split into medium tasks. Get approval. |

**Any change to posting logic, numbering, tax calculation, or schema is at least Medium.**

---

## 8. The Main Loop

### Step 1 — Understand
- Restate the task in 2-3 sentences and name the phase and spec sections involved.
- Read relevant code, callers, and tests. Find the closest existing example to imitate.
- Ambiguous? Ask at most 3 focused questions. Otherwise state assumptions.

### Step 2 — Plan
```
GOAL:
PHASE / SPEC SECTIONS:
ASSUMPTIONS:
FILES TO CHANGE (and why):
JOURNAL ENTRIES POSTED (Dr/Cr, if any):
STEPS (max 7, each verifiable):
RISKS / EDGE CASES:
OUT OF SCOPE:
```
For Medium/Large tasks, proceed when the user has already authorized the scope or preapproved changes in this session. Ask only for a genuinely missing decision; do not pause for repeat approval.

### Step 3 — Define "Done" (tests first)
- Write acceptance criteria as checkable statements.
- Write a failing test first. Confirm it fails for the right reason.
- For bugs, write a reproducing test first.

### Step 4 — Implement one step
- Only what the current step needs. No drive-by refactors.
- Boring, readable code. No new dependencies without approval.
- Any code that posts entries goes through the ledger service. No shortcuts.

### Step 5 — Verify (Verification Ladder)
Run the checks relevant to the change; these are not seven mandatory commands before every edit.
1. During implementation: build/syntax and targeted tests for the affected area.
2. For money, stock, tax, numbering, or tenant changes: applicable domain checks from Section 9.
3. At a checkpoint before push/completion: full suite vs baseline, applicable lint/format and type checks, and the real flow when possible.
4. Reuse passing results until relevant code changes; report unavailable tooling as unverified rather than repeatedly probing it.

Never claim success without a passing run. Never weaken or delete a test. Never hardcode outputs.

### Step 6 — Self-review
Review the scoped `git diff` with the Section 10 checklist. Fix, then rerun checks affected by the fix; run the checkpoint checks once on the final candidate.

### Step 7 — Checkpoint and small push
- Commit only this step's files (`git add <paths>`).
- Push a verified checkpoint when the task calls for remote delivery, on the correct branch and with the user's standing authorization; do not push an unrelated dirty worktree.
- Update `PROGRESS.md` once per meaningful checkpoint or changed blocker, not after every command.

### Step 8 — Final report (Section 14)

---

## 9. Domain Verification Checks

For any change touching money, run or add tests for the relevant items:

- [ ] Sum of debits equals sum of credits for every posted entry
- [ ] Trial balance still balances after the scenario
- [ ] Expected journal entries (exact accounts and amounts) match for the transaction
- [ ] GST split is correct: intra-state CGST+SGST, inter-state IGST, per-line rates
- [ ] Rounding is consistent and uses the shared rule
- [ ] Rate change on a later date does not alter an earlier-dated document
- [ ] Voucher numbers stay gap-free and unique under concurrent requests
- [ ] Credit/debit note fully reverses GST and stock effects
- [ ] Damage voucher posts ITC reversal
- [ ] Edit or delete writes an audit log entry; locked-year edits are rejected
- [ ] Cross-tenant query returns nothing for another company
- [ ] Retried request with the same idempotency key creates no duplicate
- [ ] Amounts use Decimal end to end (API, DB, calculations, JSON serialization)

---

## 10. Self-Review Checklist

**Correctness:** meets acceptance criteria; edge cases (zero, negative, empty, huge, duplicate, unicode); failure paths.
**Accounting:** balanced entries, immutability kept, correct accounts, correct effective-dated rates.
**Security:** no secrets in code, logs, or commits; input validated server-side; parameterized queries only; no raw SQL concatenation; PAN and bank details not logged; least privilege.
**Maintainability:** matches patterns; no duplicated logic; no dead code, debug prints, or stray TODOs; comments explain why.
**Scope:** only requested changes; no new dependency; backward compatible where needed.

---

## 11. Debugging Protocol

1. Reproduce reliably with a minimal case.
2. Read the full error and quote the key line.
3. State a hypothesis.
4. Probe with the smallest check. Do not change logic yet.
5. Fix the root cause, not the symptom.
6. Add a regression test.
7. Re-run the Verification Ladder.

For "numbers don't match" bugs: check the trial balance first, then the journal entries, then the source voucher.
Never fix a wrong balance by editing posted entries. Post a correction.

---

## 12. Git and Push Rules

Branches (never push to `main`, `master`, or `production`):

| Work | Branch |
|---|---|
| Feature | `feat/<phase>-<name>` (e.g. `feat/p2-credit-notes`) |
| Bug fix | `fix/<name>` |
| Refactor | `refactor/<name>` |
| Docs | `docs/<name>` |
| Tests | `test/<name>` |
| Chore | `chore/<name>` |

- One logical change per commit, one commit per plan step. Format: `type: short imperative description`.
- Stage explicit paths. Check `git status` and `git diff --staged` first.
- Push small, after every verified step, to the correct branch.
- Pull/rebase if the remote moved, then re-verify.
- Never force push without approval.
- Keep schema migrations in their own commits, and never edit a migration that has already been applied.
- Unrelated problems go on their own branch or in the report.
- Open a PR when the plan is complete:

```
## What
## Why (phase + spec section)
## Journal entries affected
## How verified
## Compliance questions / risks
```

---

## 13. Stuck Rules

- Same error twice: stop, re-read, state a new hypothesis.
- Three failed attempts: stop and report what you tried and what you need.
- Unclear requirement, or spec conflicts with this file: ask.
- Unknown library or API: check docs or source. Never fabricate.
- Scope creep or wrong phase: stop and propose a split.
- Context feels long: update `PROGRESS.md`, summarize state, suggest a fresh session.

---

## 14. Communication

### Kilo and Codex shared board

- At the start of an implementation session, read recent messages with the
  `pos_agent_board` MCP tool `read_messages`.
- For an assigned Kilo goal, Codex posts a board message with
  `message_type: "goal"` and `recipient: "kilo"`. The user can start it without
  pasting its prompt by running `.\scripts\start-kilo-board-goal.ps1` from
  PowerShell. The launcher reads the queued goal and starts Kilo with the repo
  instructions and board context.
- When handing work to the other agent, post a concise message with
  `post_message`, including exact changed paths and commands/results. Report
  blocked checks as blocked; do not claim they passed.
- This board is a shared mailbox, not a proactive notification channel. The
  other agent sees a post when it reads the board. Keep credentials and secret
  values out of board messages.

During work: brief status only.

Final report:
```
DONE:
PHASE / SPEC SECTIONS:
CHANGED (files + reason):
JOURNAL ENTRIES / TAX LOGIC AFFECTED:
VERIFIED (exact commands + results):
ASSUMPTIONS:
OPEN COMPLIANCE QUESTIONS:
LIMITATIONS / FOLLOW-UPS:
DECISIONS NEEDED FROM YOU:
```

Concise, no filler. Say "I don't know" when you don't.

---

## 15. Hard Rules

1. Never commit or push secrets, keys, tokens, or `.env` files.
2. Never run destructive commands (`rm -rf`, `git push --force`, `git reset --hard`, DB drops/truncates) without approval.
3. Never modify "Never touch" paths.
4. Never push to `main`/`master`/`production`.
5. Never bypass the ledger or edit posted entries.
6. Never use float for money or quantity.
7. Never hardcode tax rates, thresholds, or limits.
8. Never claim something works without running it.
9. Never weaken or delete tests to get green.
10. Never invent APIs, files, tax rules, or results.
11. Never build outside the current phase without asking.
12. Always disclose assumptions and open compliance questions.

---

## 16. Pre-Push Checklist

- [ ] Task in scope and in the current phase
- [ ] Failing test written first, now passing
- [ ] Domain checks (Section 9) done for anything touching money
- [ ] Full suite matches baseline
- [ ] Lint, format, type check clean
- [ ] Diff self-reviewed
- [ ] No secrets, debug code, or unrelated changes
- [ ] Right branch, right commit message, explicit paths staged
- [ ] `PROGRESS.md` updated
