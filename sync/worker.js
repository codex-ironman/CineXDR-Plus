// StreamLah's sync: what a person watches, keeps and chooses, across their devices.
// Deployed as streamlah-sync (wrangler.toml) and, while apps with the old address are about, as skystream-sync
// (wrangler.old.toml): the same code and the same database. SkyStream Dev's apps are turned away (notApp).
//
// A person's devices share a random sync code. The code is never stored: its
// SHA-256 names their space. Entries are last-writer-wins by the device's
// updatedAt; every accepted write gets the space's next sequence number, and a
// device asks for everything after the last number it saw.
//
// Pairing a TV without typing the code: the TV asks for a 6-digit PIN
// (POST /v1/pair), shows it, and polls GET /v1/pair/<pin>; a device that is
// already syncing sends its code for that PIN (POST /v1/pair/<pin>).

import { introDb, forgetSends } from './skips.js';

const KINDS = new Set(['h', 'b', 'p', 'k']); // history, bookmarks, profiles, API keys (encrypted on the device)
const MAX_ENTRIES = 500;
const MAX_DATA = 16 * 1024;
const PIN_TTL = 10 * 60 * 1000;
const CODE_RE = /^[A-Z2-9]{20}$/;

const json = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' },
  });

async function spaceOf(code) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(code));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

function codeFrom(request) {
  const auth = request.headers.get('authorization') || '';
  const code = auth.replace(/^Bearer\s+/i, '').replace(/[\s-]/g, '').toUpperCase();
  return CODE_RE.test(code) ? code : null;
}

/** Which address a device came by: "new" (streamlah-sync) or "old" (skystream-sync), so the old one can go once nobody uses it. */
export const via = (request) => (new URL(request.url).hostname.startsWith('streamlah-sync') ? 'new' : 'old');

// The device asking, recorded so every device can list the others, and by which address it came.
function seen(env, space, request) {
  const id = (request.headers.get('x-device-id') || '').slice(0, 40);
  if (!/^[A-Za-z0-9_-]{8,40}$/.test(id)) return null;
  const name = (request.headers.get('x-device-name') || 'Device').slice(0, 60);
  return env.DB.prepare(
    `INSERT INTO devices (space, id, name, last_seen, via) VALUES (?, ?, ?, ?, ?)
     ON CONFLICT (space, id) DO UPDATE SET name = excluded.name, last_seen = excluded.last_seen, via = excluded.via`,
  ).bind(space, id, name, Date.now(), via(request));
}

async function existing(env, space) {
  return env.DB.prepare('SELECT seq FROM spaces WHERE space = ?').bind(space).first();
}

async function handle(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, '');
  if (request.method === 'OPTIONS') {
    return new Response(null, {
      headers: {
        'access-control-allow-origin': '*',
        'access-control-allow-headers': 'authorization, content-type, x-device-id, x-device-name',
        'access-control-allow-methods': 'GET, POST, DELETE, OPTIONS',
      },
    });
  }

  if (path === '/join' || path === '') return joinPage();

  // Skip times marked in the player, sent on to IntroDB with StreamLah's key (skips.js).
  if (path === '/v1/introdb' && request.method === 'POST') return introDb(request, env);

  // Create a space for a new code (the device made the code).
  if (path === '/v1/spaces' && request.method === 'POST') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    await env.DB.prepare('INSERT OR IGNORE INTO spaces (space, seq, created_at) VALUES (?, 0, ?)')
      .bind(space, Date.now())
      .run();
    return json({ ok: true });
  }

  // Everything after a sequence number.
  if (path === '/v1/changes' && request.method === 'GET') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    const row = await existing(env, space);
    if (!row) return json({ error: 'unknown code' }, 404);
    const mark = seen(env, space, request);
    if (mark) await mark.run();
    const since = Number(url.searchParams.get('since') || 0) || 0;
    const { results } = await env.DB.prepare(
      'SELECT kind, k, updated_at, deleted, data, seq FROM entries WHERE space = ? AND seq > ? ORDER BY seq LIMIT 5000',
    )
      .bind(space, since)
      .all();
    return json({
      seq: row.seq,
      entries: results.map((r) => ({
        kind: r.kind,
        key: r.k,
        updatedAt: r.updated_at,
        deleted: !!r.deleted,
        data: r.data ? JSON.parse(r.data) : null,
      })),
    });
  }

  // Changes from a device; older than what the space holds are ignored.
  if (path === '/v1/push' && request.method === 'POST') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    if (!(await existing(env, space))) return json({ error: 'unknown code' }, 404);
    let body;
    try {
      body = await request.json();
    } catch {
      return json({ error: 'bad json' }, 400);
    }
    const entries = Array.isArray(body?.entries) ? body.entries : [];
    if (entries.length > MAX_ENTRIES) return json({ error: 'too many' }, 413);
    const stmts = [env.DB.prepare('UPDATE spaces SET seq = seq + 1 WHERE space = ?').bind(space)];
    const mark = seen(env, space, request);
    if (mark) stmts.push(mark);
    for (const e of entries) {
      if (!KINDS.has(e?.kind) || typeof e.key !== 'string' || e.key.length > 600) continue;
      const updatedAt = Number(e.updatedAt) || 0;
      const data = e.deleted ? null : JSON.stringify(e.data ?? null);
      if (data && data.length > MAX_DATA) continue;
      stmts.push(
        env.DB.prepare(
          `INSERT INTO entries (space, kind, k, updated_at, deleted, data, seq)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6, (SELECT seq FROM spaces WHERE space = ?1))
           ON CONFLICT (space, kind, k) DO UPDATE SET
             updated_at = excluded.updated_at, deleted = excluded.deleted,
             data = excluded.data, seq = excluded.seq
           WHERE excluded.updated_at > entries.updated_at`,
        ).bind(space, e.kind, e.key, updatedAt, e.deleted ? 1 : 0, data),
      );
    }
    await env.DB.batch(stmts);
    return json({ ok: true });
  }

  // The devices in a space, most recent first; DELETE /v1/devices/<id> removes one from the list.
  if (path === '/v1/devices' && request.method === 'GET') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    if (!(await existing(env, space))) return json({ error: 'unknown code' }, 404);
    const { results } = await env.DB.prepare(
      'SELECT id, name, last_seen FROM devices WHERE space = ? ORDER BY last_seen DESC LIMIT 50',
    )
      .bind(space)
      .all();
    return json({ devices: results.map((r) => ({ id: r.id, name: r.name, lastSeen: r.last_seen })) });
  }
  const dev = path.match(/^\/v1\/devices\/([A-Za-z0-9_-]{8,40})$/);
  if (dev && request.method === 'DELETE') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    await env.DB.prepare('DELETE FROM devices WHERE space = ? AND id = ?').bind(await spaceOf(code), dev[1]).run();
    return json({ ok: true });
  }

  // Pairing by PIN.
  if (path === '/v1/pair' && request.method === 'POST') {
    await env.DB.prepare('DELETE FROM pairings WHERE expires_at < ?').bind(Date.now()).run();
    for (let i = 0; i < 5; i++) {
      const pin = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000));
      const res = await env.DB.prepare('INSERT OR IGNORE INTO pairings (pin, code, expires_at) VALUES (?, NULL, ?)')
        .bind(pin, Date.now() + PIN_TTL)
        .run();
      if (res.meta.changes) return json({ pin, expiresIn: PIN_TTL / 1000 });
    }
    return json({ error: 'busy' }, 503);
  }
  const pair = path.match(/^\/v1\/pair\/(\d{6})$/);
  if (pair && request.method === 'GET') {
    const row = await env.DB.prepare('SELECT code, expires_at FROM pairings WHERE pin = ?').bind(pair[1]).first();
    if (!row || row.expires_at < Date.now()) return json({ error: 'expired' }, 404);
    if (!row.code) return json({ waiting: true });
    await env.DB.prepare('DELETE FROM pairings WHERE pin = ?').bind(pair[1]).run();
    return json({ code: row.code });
  }
  if (pair && request.method === 'POST') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    if (!(await existing(env, await spaceOf(code)))) return json({ error: 'unknown code' }, 404);
    const res = await env.DB.prepare(
      'UPDATE pairings SET code = ? WHERE pin = ? AND code IS NULL AND expires_at >= ?',
    )
      .bind(code, pair[1], Date.now())
      .run();
    return res.meta.changes ? json({ ok: true }) : json({ error: 'expired' }, 404);
  }

  return json({ error: 'not found' }, 404);
}

// The page a QR code opens on a phone: shows the code (kept in the #fragment,
// which never reaches this server) with a copy button.
function joinPage() {
  const html = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<title>SkyStream sync code</title>
<style>body{font-family:system-ui;background:#0b0b0f;color:#eee;display:flex;min-height:90vh;align-items:center;justify-content:center;text-align:center}
code{display:block;font-size:26px;letter-spacing:2px;margin:18px 0;color:#fff}button{font-size:18px;padding:12px 22px;border-radius:12px;border:0;background:#6d8cff;color:#fff}</style>
<div><h2>SkyStream sync code</h2><p>In SkyStream: Settings &rsaquo; Sync &rsaquo; Join with a code</p>
<code id="c">-</code><button onclick="navigator.clipboard.writeText(c.textContent).then(()=>this.textContent='Copied')">Copy code</button></div>
<script>c.textContent=decodeURIComponent(location.hash.slice(1))||'-'</script>`;
  return new Response(html, { headers: { 'content-type': 'text/html; charset=utf-8' } });
}

// Once a day: syncs no device has used for six months go, with everything in
// them (a sync's last use is its devices' newest sync, or when it was made if
// no device ever reported in). Expired PINs go too.
const IDLE = 182 * 24 * 60 * 60 * 1000;

async function cleanUp(env) {
  const cutoff = Date.now() - IDLE;
  const { results } = await env.DB.prepare(
    `SELECT s.space FROM spaces s
     WHERE COALESCE((SELECT MAX(d.last_seen) FROM devices d WHERE d.space = s.space), s.created_at) < ?`,
  )
    .bind(cutoff)
    .all();
  for (const { space } of results) {
    await env.DB.batch([
      env.DB.prepare('DELETE FROM entries WHERE space = ?').bind(space),
      env.DB.prepare('DELETE FROM devices WHERE space = ?').bind(space),
      env.DB.prepare('DELETE FROM spaces WHERE space = ?').bind(space),
    ]);
  }
  await env.DB.prepare('DELETE FROM pairings WHERE expires_at < ?').bind(Date.now()).run();
  await forgetSends(env);
  return results.length;
}

/**
 * SkyStream Dev, which this served before: its apps are Flutter's, whose requests say "Dart/…" (dart:io) where
 * StreamLah's never do (OkHttp, Apple's). StreamLah sends x-app: streamlah too, from the version that moved here.
 */
export function notApp(request) {
  if (request.headers.get('x-app') === 'streamlah') return false;
  return /^Dart\//i.test(request.headers.get('user-agent') || '');
}

export default {
  async scheduled(event, env, ctx) {
    ctx.waitUntil(cleanUp(env));
  },

  async fetch(request, env) {
    if (notApp(request)) return json({ error: 'app', message: 'This sync is StreamLah\'s.' }, 403);
    try {
      return await handle(request, env);
    } catch (e) {
      return json({ error: 'server' }, 500);
    }
  },
};
