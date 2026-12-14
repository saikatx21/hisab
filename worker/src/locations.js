/**
 * F2: stock locations (godowns/stores).
 *
 * Pure validation + DB helpers, following the party_groups shape in index.js
 * (one name per company, unique). Kept in its own module because fifo.js and
 * index.js both need getOrCreateMainLocation — index.js for every lot-writing
 * endpoint that hasn't been given an explicit location yet, fifo.js nowhere
 * (it stays DB-agnostic of "which location is default").
 */

export class LocationError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.status = status;
  }
}

export function validateLocationName(name) {
  if (typeof name !== 'string') throw new LocationError('name must be a string');
  const n = name.trim();
  if (!n || n.length > 100) throw new LocationError('name is required and must be at most 100 chars');
  return n;
}

export async function listLocations(db, companyId) {
  const { results } = await db.prepare(
    "SELECT id, name, is_active, created_at FROM locations WHERE company_id = ? AND location_role = 'stock' ORDER BY name",
  ).bind(companyId).all();
  return results;
}

export async function createLocation(db, companyId, name) {
  const n = validateLocationName(name);
  const id = `loc_${companyId}_${crypto.randomUUID()}`;
  try {
    await db.prepare(
      'INSERT INTO locations (id, company_id, name) VALUES (?, ?, ?)',
    ).bind(id, companyId, n).run();
  } catch (err) {
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      throw new LocationError('a location with that name already exists', 409);
    }
    throw err;
  }
  return { id, companyId, name: n };
}

/**
 * Every company that predates locations already has 'loc_main_<companyId>'
 * from the 0040 backfill (as long as it had at least one stock_lots row when
 * that migration ran). A company created AFTER 0040 — or one that had zero
 * stock at that time — has no location row at all yet. This creates "Main"
 * on first use rather than assuming it exists, so a brand-new company's
 * first opening-stock/purchase call has somewhere to point its lot.
 *
 * Idempotent: INSERT OR IGNORE means a race between two requests both
 * calling this for the same company resolves to the same single row either
 * way, not a thrown UNIQUE error on the loser.
 */
export async function getOrCreateMainLocation(db, companyId) {
  const id = `loc_main_${companyId}`;
  await db.prepare(
    'INSERT OR IGNORE INTO locations (id, company_id, name) VALUES (?, ?, ?)',
  ).bind(id, companyId, 'Main').run();
  return id;
}

/** Find or create a named per-company location for item-master defaults. */
export async function getOrCreateLocation(db, companyId, name) {
  const n = validateLocationName(name);
  const id = `loc_${companyId}_${crypto.randomUUID()}`;
  await db.prepare(
    'INSERT OR IGNORE INTO locations (id, company_id, name) VALUES (?, ?, ?)',
  ).bind(id, companyId, n).run();
  const row = await db.prepare(
    'SELECT id FROM locations WHERE company_id = ? AND name = ?',
  ).bind(companyId, n).first();
  if (!row) throw new LocationError('could not resolve item location', 500);
  return row.id;
}

/** A system-owned location for outbound Delivery Challan stock. */
export async function getOrCreateDeliveryTransitLocation(db, companyId) {
  const existing = await db.prepare(
    "SELECT id FROM locations WHERE company_id = ? AND location_role = 'delivery_transit'",
  ).bind(companyId).first();
  if (existing) return existing.id;
  const id = `loc_delivery_transit_${companyId}`;
  await db.prepare(
    "INSERT OR IGNORE INTO locations (id, company_id, name, location_role) VALUES (?, ?, ?, 'delivery_transit')",
  ).bind(id, companyId, 'Delivery Transit').run();
  const created = await db.prepare(
    "SELECT id FROM locations WHERE company_id = ? AND location_role = 'delivery_transit'",
  ).bind(companyId).first();
  if (!created) throw new LocationError('could not create delivery transit location', 500);
  return created.id;
}
