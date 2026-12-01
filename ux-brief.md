# Hisab Android POS/Home — UX Brief

**Status:** Phase 2 UX discovery approved; awaiting approval to begin Phase 3 visual design.
**Scope:** Native Android Home and POS. This brief describes presentation and interaction; it does not authorize changes to accounting or sale behavior.

## Problem and user

Mobile hawkers need to find products and charge sales quickly while selling in changing locations. Extra steps, poor outdoor legibility, or unclear recovery can cost time and sales.

The primary user owns or operates the business, sells goods while moving, and uses an Android phone with varied screen size and lighting. Product discovery is a mix of text search, barcode scanning, categories, and favorites. Connectivity is usually reliable; existing queued-sale recovery must remain understandable when it is not.

## UX concept

**Home workbench + one-screen live sale.** Home remains a useful launch point for daily jobs, with Sell easy to reach. POS keeps item discovery, the live basket, total, and charge action together instead of splitting checkout into a wizard. Supporting payment, customer, print, and share actions remain available but visually secondary.

## Journey map

| Stage | User goal and action | UX opportunity |
|---|---|---|
| Open Home | Check company/local work state and start Sell | Keep Sell easy to reach while retaining Stock, Books, and More |
| Find items | Type a name/code, scan, or tap a product | Return useful matches quickly and explain empty results |
| Build sale | Add items and adjust quantities | Keep basket and running total visible; explain stock limits at the affected item |
| Charge | Choose payment; provide a customer for credit or configure split amounts if required | Make requirements and amount due easy to see and correct |
| Complete or recover | Charge, then print/share; inspect pending/rejected state when needed | Distinguish posted, waiting-to-sync, and rejected; provide the existing retry path |

## Core user flows

### Home to sale

Home → Sell → one-screen sale. Search/type, scan, and product tiles all add to the same live basket.

### Successful sale

Add items → review quantities and total → choose payment details when needed → Charge → sale posts → basket clears → print/share remains available.

### Item not found or stock too low

Search/scan → no match or insufficient stock → explain the issue → keep the user in the sale so they can correct the entry or quantity.

### Charge blocked by a requirement

Empty basket, unavailable server/catalogue, missing credit customer, or invalid split amounts → explain the specific requirement → retain the current sale for correction.

### Network interruption or server rejection

Charging first persists the sale intent locally. If the server cannot be reached, the sale stays pending and the existing sync worker is queued. A permanent server rejection remains visible as rejected. The queue view shows pending/rejected sales and offers retry when available. Pending must never be presented as posted.

## Information architecture

- **Home workbench:** company identity; Sell entry; Stock, Books, and More shortcuts; local catalogue and sale-sync snapshot.
- **Sell:** item entry/search and scan; product results; live basket; total; payment controls; Charge; secondary clear, print, and share actions; sync status and queue recovery.
- **Supporting destinations:** Stock, Books, and More remain reachable through Home/navigation and outside the primary item-to-charge path.

## Screen inventory

| Screen | Purpose / single primary action | Secondary actions and content priority | States to design |
|---|---|---|---|
| Home workbench | Start a sale | Stock, Books, More; company and local-work snapshot | Loading, signed out/company unavailable, populated snapshot, snapshot error |
| One-screen live sale (hero) | Charge the current sale | Search/type, scan, tap item, edit quantity, clear sale, payment/customer/split setup, print/share, queue status | Empty basket, results/no match, low stock, catalogue loading/refresh/error, ready, charging, posted, pending sync, rejected |
| Sale queue/status | Review unsynced or rejected sales | Retry failed sales; close | Empty, pending, rejected, retry unavailable |

**Hero screen:** The live sale. It supports the highest-priority job—finding items and charging—and keeps the basket visible throughout checkout.

## UX principles

1. Keep item finding, basket, and total together; avoid wizard steps.
2. Make primary actions reachable one-handed and usable across screen sizes, lighting, and larger text.
3. Explain stock and checkout problems where they occur, with a direct recovery path.
4. State sync status plainly; never label a queued sale as posted.
5. Use short, calm language: “No matching item,” “Only 2 available,” “Waiting to sync,” and “Sale posted.”

## Success measure

Reduce taps and elapsed time from finding an item to charging. Establish the current baseline before choosing a numeric target.

## Open UX questions

- Numeric success target after baseline measurement.
- Home information hierarchy among its several useful jobs.
- Language/localization requirements.
- Needs of staff, bookkeepers, and other secondary roles.
- Error-state details for payment/charge failures beyond the existing behaviors.
