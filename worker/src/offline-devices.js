const DEVICE_ROLES = new Set(['owner', 'admin', 'accountant', 'sales', 'inventory', 'auditor']);
const DEVICE_STATES = new Set(['pending', 'active', 'revoked']);
const encoder = new TextEncoder();

function result(status, body) { return { status, body }; }

function adminSession(auth) {
  return auth?.authType === 'session' && Number.isSafeInteger(auth.userId) && auth.userId > 0;
}

/** A writer assignment permanently fences legacy sale, journal, Expense, and Other Income posting for this company. */
export async function hasLocalPrimaryWriterHistory(env) {
  try {
    return Boolean(await env.DB.prepare(
      `SELECT 1 AS assigned FROM offline_sync_device_events
        WHERE company_id = ?
          AND CASE
                WHEN json_valid(after_json) THEN json_extract(after_json, '$.is_primary_writer')
                ELSE 0
              END = 1
        LIMIT 1`,
    ).bind(env.COMPANY_ID).first());
  } catch (error) {
    // Before the device-registry migration exists, no local writer can be
    // assigned yet, so legacy Worker sales remain available during rollout.
    if (/no such table:\s*offline_sync_device_events/i.test(String(error?.message ?? error))) return false;
    throw error;
  }
}

async function requestBody(request) {
  const raw = await request.text();
  if (encoder.encode(raw).byteLength > 8192) throw new TypeError('device request exceeds 8 KiB');
  let body;
  try { body = JSON.parse(raw); } catch { throw new TypeError('malformed device request'); }
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new TypeError('device request must be an object');
  return body;
}

function canonicalBase64Bytes(value) {
  if (typeof value !== 'string' || value.length < 1 || value.length > 512 || !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value)) {
    throw new TypeError('public_key_spki must be base64-encoded DER');
  }
  let binary;
  try { binary = atob(value); } catch { throw new TypeError('public_key_spki must be base64-encoded DER'); }
  const bytes = Uint8Array.from(binary, char => char.charCodeAt(0));
  if (btoa(String.fromCharCode(...bytes)) !== value) throw new TypeError('public_key_spki base64 must be canonical');
  return bytes;
}

function ecdsaDerToRaw(signature) {
  if (signature.length < 8 || signature[0] !== 0x30 || signature[1] !== signature.length - 2) throw new TypeError('invalid ECDSA signature');
  let offset = 2;
  const integers = [];
  for (let part = 0; part < 2; part++) {
    if (signature[offset++] !== 0x02) throw new TypeError('invalid ECDSA signature');
    const length = signature[offset++];
    if (!length || length > 33 || offset + length > signature.length) throw new TypeError('invalid ECDSA signature');
    let integer = signature.slice(offset, offset + length);
    offset += length;
    while (integer.length > 32 && integer[0] === 0) integer = integer.slice(1);
    if (integer.length > 32 || (integer.length > 1 && integer[0] === 0)) throw new TypeError('invalid ECDSA signature');
    const padded = new Uint8Array(32);
    padded.set(integer, 32 - integer.length);
    integers.push(padded);
  }
  if (offset !== signature.length) throw new TypeError('invalid ECDSA signature');
  const raw = new Uint8Array(64);
  raw.set(integers[0], 0);
  raw.set(integers[1], 32);
  return raw;
}

/** Verify the exact unsigned JSON bytes signed by the enrolled Android key. */
export async function verifyOfflineDeviceSignature(raw, body, env, auth) {
  const unauthorized = { ok: false, status: 401, error: 'device signature is invalid or device is not an active primary writer' };
  if (auth?.authType !== 'session' || !Number.isSafeInteger(auth.userId) || auth.userId < 1) return unauthorized;
  if (typeof body?.device_id !== 'string' || !/^[0-9a-f]{64}$/.test(body.device_id) || typeof body.signature !== 'string') return unauthorized;
  const suffix = /,"signature":"([A-Za-z0-9+/]+={0,2})"}$/.exec(raw);
  if (!suffix || suffix[1] !== body.signature) return unauthorized;
  const unsignedRaw = `${raw.slice(0, suffix.index)}}`;
  let signedBody;
  try { signedBody = JSON.parse(unsignedRaw); } catch { return unauthorized; }
  if (signedBody.signature !== undefined || signedBody.device_id !== body.device_id) return unauthorized;
  const device = await env.DB.prepare(
    `SELECT public_key_spki, user_id FROM offline_sync_devices
      WHERE company_id = ? AND device_id = ? AND status = 'active'
        AND is_primary_writer = 1 AND role IN ('owner', 'admin')`,
  ).bind(env.COMPANY_ID, body.device_id).first();
  if (!device || Number(device.user_id) !== auth.userId) return unauthorized;
  try {
    const publicKey = await crypto.subtle.importKey(
      'spki', canonicalBase64Bytes(device.public_key_spki),
      { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify'],
    );
    const signature = ecdsaDerToRaw(canonicalBase64Bytes(body.signature));
    const valid = await crypto.subtle.verify(
      { name: 'ECDSA', hash: 'SHA-256' }, publicKey, signature, encoder.encode(unsignedRaw),
    );
    return valid ? { ok: true, deviceId: body.device_id } : unauthorized;
  } catch {
    return unauthorized;
  }
}

async function validatePublicKey(publicKeySpki, requestedDeviceId) {
  const bytes = canonicalBase64Bytes(publicKeySpki);
  try {
    await crypto.subtle.importKey('spki', bytes, { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  } catch {
    throw new TypeError('public_key_spki must contain a P-256 ECDSA public key');
  }
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
  const deviceId = [...digest].map(byte => byte.toString(16).padStart(2, '0')).join('');
  if (requestedDeviceId !== deviceId) throw new TypeError('device_id does not match the public key');
  return deviceId;
}

function publicDevice(row) {
  return {
    device_id: row.device_id,
    user_id: Number(row.user_id),
    display_name: row.display_name,
    role: row.role,
    status: row.status,
    is_primary_writer: row.is_primary_writer === 1,
    created_at: row.created_at,
    updated_at: row.updated_at,
    last_seen_at: row.last_seen_at,
  };
}

function auditShape(row) {
  const device = publicDevice(row);
  return JSON.stringify(device);
}

function constraintResult(error) {
  const message = String(error?.message ?? error);
  if (/idx_offline_sync_devices_single_writer|UNIQUE constraint failed: offline_sync_devices\.company_id/i.test(message)) {
    return result(409, { error: 'company already has an active posting device' });
  }
  if (/offline_sync_devices|FOREIGN KEY constraint failed|CHECK constraint failed/i.test(message)) {
    return result(400, { error: 'device assignment violates company or role constraints' });
  }
  return null;
}

async function assignedUser(env, companyId, userId) {
  if (!Number.isSafeInteger(userId) || userId < 1) throw new TypeError('user_id must be a positive integer');
  const user = await env.DB.prepare(
    'SELECT id, role FROM auth_users WHERE id = ? AND company_id = ? AND is_active = 1',
  ).bind(userId, companyId).first();
  if (!user) throw new TypeError('user is not active in this company');
  return user;
}

function validateRole(role, user) {
  if (typeof role !== 'string' || !DEVICE_ROLES.has(role)) throw new TypeError('role is invalid');
  if (user.role !== role) throw new TypeError('device role must match the assigned user role');
}

function validateWriter(role, status, writer) {
  if (typeof writer !== 'boolean') throw new TypeError('is_primary_writer must be a boolean');
  if (writer && status !== 'active') throw new TypeError('only an active device can be the posting device');
  if (writer && role !== 'owner' && role !== 'admin') throw new TypeError('only an owner or admin device can be the posting device');
}

export async function listOfflineDevices(env, auth) {
  if (!adminSession(auth)) return result(403, { error: 'a named admin session is required' });
  const { results = [] } = await env.DB.prepare(
    `SELECT device_id, user_id, display_name, role, status, is_primary_writer,
            created_at, updated_at, last_seen_at
       FROM offline_sync_devices WHERE company_id = ?
      ORDER BY created_at, device_id LIMIT 500`,
  ).bind(env.COMPANY_ID).all();
  return result(200, { devices: results.map(publicDevice) });
}

export async function enrollOfflineDevice(request, env, auth) {
  if (!adminSession(auth)) return result(403, { error: 'a named admin session is required' });
  let body;
  let deviceId;
  let user;
  try {
    body = await requestBody(request);
    const allowed = new Set(['device_id', 'public_key_spki', 'user_id', 'display_name', 'role', 'is_primary_writer']);
    if (Object.keys(body).some(key => !allowed.has(key))) throw new TypeError('device request contains an unsupported field');
    deviceId = await validatePublicKey(body.public_key_spki, body.device_id);
    user = await assignedUser(env, env.COMPANY_ID, body.user_id);
    validateRole(body.role, user);
    if (typeof body.display_name !== 'string' || !body.display_name.trim() || body.display_name.trim().length > 80) {
      throw new TypeError('display_name must contain 1 to 80 characters');
    }
    validateWriter(body.role, 'active', body.is_primary_writer);
  } catch (error) {
    if (error instanceof TypeError || error instanceof SyntaxError) return result(400, { error: error.message });
    throw error;
  }

  const row = {
    company_id: env.COMPANY_ID,
    device_id: deviceId,
    user_id: user.id,
    public_key_spki: body.public_key_spki,
    display_name: body.display_name.trim(),
    role: body.role,
    status: 'active',
    is_primary_writer: Number(body.is_primary_writer),
  };
  try {
    const insert = env.DB.prepare(
      `INSERT INTO offline_sync_devices
         (company_id, device_id, user_id, public_key_spki, display_name, role, status, is_primary_writer, assigned_by)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
    ).bind(row.company_id, row.device_id, row.user_id, row.public_key_spki, row.display_name,
      row.role, row.status, row.is_primary_writer, auth.userId);
    const audit = env.DB.prepare(
      `INSERT INTO offline_sync_device_events
         (company_id, device_id, actor_user_id, event_type, after_json)
       VALUES (?, ?, ?, 'enrolled', ?)`,
    ).bind(row.company_id, row.device_id, auth.userId, auditShape({ ...row, created_at: null, updated_at: null, last_seen_at: null }));
    await env.DB.batch([insert, audit]);
    const saved = await env.DB.prepare(
      `SELECT device_id, user_id, display_name, role, status, is_primary_writer,
              created_at, updated_at, last_seen_at
         FROM offline_sync_devices WHERE company_id = ? AND device_id = ?`,
    ).bind(env.COMPANY_ID, deviceId).first();
    return result(201, { device: publicDevice(saved) });
  } catch (error) {
    const mapped = constraintResult(error);
    if (mapped) return mapped;
    throw error;
  }
}

export async function updateOfflineDevice(deviceId, request, env, auth) {
  if (!adminSession(auth)) return result(403, { error: 'a named admin session is required' });
  if (!/^[0-9a-f]{64}$/.test(deviceId)) return result(400, { error: 'device id is invalid' });
  let body;
  try {
    body = await requestBody(request);
    const allowed = new Set(['user_id', 'display_name', 'role', 'status', 'is_primary_writer']);
    if (Object.keys(body).length === 0 || Object.keys(body).some(key => !allowed.has(key))) {
      throw new TypeError('device update fields are invalid');
    }
    if (body.status !== undefined && (typeof body.status !== 'string' || !DEVICE_STATES.has(body.status))) {
      throw new TypeError('status is invalid');
    }
    if (body.display_name !== undefined && (typeof body.display_name !== 'string' || !body.display_name.trim() || body.display_name.trim().length > 80)) {
      throw new TypeError('display_name must contain 1 to 80 characters');
    }
    if (body.is_primary_writer !== undefined && typeof body.is_primary_writer !== 'boolean') {
      throw new TypeError('is_primary_writer must be a boolean');
    }
  } catch (error) {
    if (error instanceof TypeError || error instanceof SyntaxError) return result(400, { error: error.message });
    throw error;
  }

  const existing = await env.DB.prepare(
    `SELECT company_id, device_id, user_id, display_name, role, status, is_primary_writer,
            created_at, updated_at, last_seen_at
       FROM offline_sync_devices WHERE company_id = ? AND device_id = ?`,
  ).bind(env.COMPANY_ID, deviceId).first();
  if (!existing) return result(404, { error: 'device not found' });

  const userId = body.user_id ?? Number(existing.user_id);
  const role = body.role ?? existing.role;
  const status = body.status ?? existing.status;
  const writer = body.is_primary_writer ?? (existing.is_primary_writer === 1);
  const displayName = body.display_name?.trim() ?? existing.display_name;
  let user;
  try {
    user = await assignedUser(env, env.COMPANY_ID, userId);
    validateRole(role, user);
    validateWriter(role, status, writer);
  } catch (error) {
    if (error instanceof TypeError) return result(400, { error: error.message });
    throw error;
  }

  const next = {
    ...existing,
    user_id: user.id,
    display_name: displayName,
    role,
    status,
    is_primary_writer: Number(writer),
  };
  try {
    const update = env.DB.prepare(
      `UPDATE offline_sync_devices
          SET user_id = ?, display_name = ?, role = ?, status = ?, is_primary_writer = ?,
              assigned_by = ?, updated_at = CURRENT_TIMESTAMP
        WHERE company_id = ? AND device_id = ?`,
    ).bind(next.user_id, next.display_name, next.role, next.status, next.is_primary_writer,
      auth.userId, env.COMPANY_ID, deviceId);
    const audit = env.DB.prepare(
      `INSERT INTO offline_sync_device_events
         (company_id, device_id, actor_user_id, event_type, before_json, after_json)
       VALUES (?, ?, ?, 'updated', ?, ?)`,
    ).bind(env.COMPANY_ID, deviceId, auth.userId, auditShape(existing), auditShape(next));
    await env.DB.batch([update, audit]);
    const saved = await env.DB.prepare(
      `SELECT device_id, user_id, display_name, role, status, is_primary_writer,
              created_at, updated_at, last_seen_at
         FROM offline_sync_devices WHERE company_id = ? AND device_id = ?`,
    ).bind(env.COMPANY_ID, deviceId).first();
    return result(200, { device: publicDevice(saved) });
  } catch (error) {
    const mapped = constraintResult(error);
    if (mapped) return mapped;
    throw error;
  }
}
