// StreamLah's watch party: rooms that keep people's players in step. Deployed as streamlah-party (wrangler.toml), its
// rooms those of skystream-party (wrangler.old.toml), the old address, kept while apps from before the move are about.
// SkyStream Dev's apps are turned away (apps.js).
//
// POST /v1/rooms            -> { code, hostKey }
// GET  /v1/rooms/<code>     -> whether there is such a room
// GET  /v1/rooms/<code>/ws  -> WebSocket (see room.js for what is said on it)
// GET  /p                   -> a page for someone who scans the QR with a camera
//
// A room lives in memory and the Durable Object's own storage only while it is
// used, and is deleted ten minutes after the last person leaves.

import { DurableObject } from 'cloudflare:workers';
import { due, heard, join, leave, lost, newRoom, nextDue, over, take, view } from './room.js';
import { notApp } from './apps.js';

const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const CODE = /^[A-HJ-NP-Z2-9]{6}$/;
const SECRET = /^[A-Za-z0-9_-]{16,64}$/;
const MAX_MESSAGE = 32 * 1024;

const json = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' },
  });

// Members see each other's ids, so what a device proves itself with (to come
// back as the host, say) is a secret of its own, and its id a hash of that.
async function idOf(secret) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(secret));
  return [...new Uint8Array(digest)].slice(0, 8).map((b) => b.toString(16).padStart(2, '0')).join('');
}

const random = (n) =>
  [...crypto.getRandomValues(new Uint8Array(n))].map((b) => ALPHABET[b % ALPHABET.length]).join('');

export default {
  async fetch(request, env) {
    if (notApp(request)) return json({ error: 'app', message: 'These rooms are StreamLah\'s.' }, 403);
    const path = new URL(request.url).pathname.replace(/\/+$/, '');
    if (path === '/v1/rooms' && request.method === 'POST') {
      const hostKey = random(24);
      for (let i = 0; i < 5; i++) {
        const code = random(6);
        if (await env.ROOMS.getByName(code).create(hostKey)) return json({ code, hostKey });
      }
      return json({ error: 'busy' }, 503);
    }
    const ws = /^\/v1\/rooms\/([^/]+)\/ws$/.exec(path);
    if (ws) {
      const code = ws[1].toUpperCase();
      if (!CODE.test(code)) return json({ error: 'unknown' }, 404);
      if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') return json({ error: 'websocket' }, 426);
      return env.ROOMS.getByName(code).fetch(request);
    }
    const room = /^\/v1\/rooms\/([^/]+)$/.exec(path);
    if (room && request.method === 'GET') {
      const code = room[1].toUpperCase();
      const known = CODE.test(code) && (await env.ROOMS.getByName(code).exists());
      return known ? json({ ok: true }) : json({ error: 'unknown' }, 404);
    }
    if (path === '/p' || path === '') return page();
    return json({ error: 'not found' }, 404);
  },
};

export class PartyRoom extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    ctx.blockConcurrencyWhile(async () => {
      this.room = (await ctx.storage.get('room')) ?? null;
      // A room from before there was chat.
      if (this.room && !this.room.chats) Object.assign(this.room, { chats: [], chatN: 0 });
    });
    // Answered without waking a sleeping room.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('.', '.'));
  }

  async create(hostKey) {
    if (this.room) return false;
    this.room = newRoom(hostKey, Date.now());
    await this.save();
    return true;
  }

  async exists() {
    return this.room !== null && !over(this.room, Date.now());
  }

  async save() {
    await this.ctx.storage.put('room', this.room);
    await this.ctx.storage.setAlarm(Math.max(Date.now() + 250, nextDue(this.room)));
  }

  async fetch() {
    if (!this.room || over(this.room, Date.now())) return json({ error: 'unknown' }, 404);
    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  send(ws, msg) {
    try {
      ws.send(JSON.stringify(msg));
    } catch {}
  }

  /** Everyone gets the room, each told who they are. */
  tell() {
    const now = Date.now();
    const room = view(this.room, now);
    for (const ws of this.ctx.getWebSockets()) {
      const id = ws.deserializeAttachment()?.id;
      if (id) this.send(ws, { ...room, you: id });
    }
  }

  async webSocketMessage(ws, data) {
    if (!this.room || typeof data !== 'string' || data.length > MAX_MESSAGE) return;
    let msg;
    try {
      msg = JSON.parse(data);
    } catch {
      return;
    }
    const now = Date.now();
    const tag = ws.deserializeAttachment() ?? {};
    if (msg?.t === 'ping') {
      if (tag.id) heard(this.room, tag.id, now);
      return this.send(ws, { t: 'pong', c: msg.c, s: now });
    }
    if (msg?.t === 'hello') {
      if (tag.id) return;
      if (!SECRET.test(msg.secret ?? '')) return ws.close(4000, 'bad secret');
      const id = await idOf(msg.secret);
      if (!this.room) return;
      const refused = join(this.room, id, msg, now);
      if (refused) {
        this.send(ws, { t: 'error', code: refused });
        return ws.close(4001, refused);
      }
      // A member who came back before the old connection was seen to drop.
      for (const other of this.ctx.getWebSockets()) {
        if (other !== ws && other.deserializeAttachment()?.id === id) {
          other.serializeAttachment({});
          other.close(4002, 'replaced');
        }
      }
      ws.serializeAttachment({ id, since: now, count: 0 });
      await this.save();
      this.send(ws, { t: 'chats', list: this.room.chats });
      return this.tell();
    }
    if (!tag.id) return;
    heard(this.room, tag.id, now);
    if (msg?.t === 'bye') {
      ws.serializeAttachment({});
      leave(this.room, tag.id, now, { gone: true });
      await this.save();
      this.tell();
      return ws.close(1000, 'bye');
    }
    // Nobody needs more than this; a broken or hostile client doesn't get it.
    const fresh = now - tag.since > 10_000;
    const count = fresh ? 1 : tag.count + 1;
    ws.serializeAttachment({ id: tag.id, since: fresh ? now : tag.since, count });
    if (count > 60) return;
    const done = take(this.room, tag.id, msg, now);
    if (done.react) {
      for (const other of this.ctx.getWebSockets()) {
        if (other.deserializeAttachment()?.id) this.send(other, done.react);
      }
    }
    if (done.chat) {
      await this.save();
      for (const other of this.ctx.getWebSockets()) {
        if (other.deserializeAttachment()?.id) this.send(other, done.chat);
      }
    }
    if (done.error) this.send(ws, { t: 'error', code: done.error });
    if (done.kick) {
      for (const other of this.ctx.getWebSockets()) {
        if (other.deserializeAttachment()?.id !== done.kick) continue;
        this.send(other, { t: 'error', code: 'removed' });
        other.serializeAttachment({});
        other.close(4005, 'removed');
      }
    }
    if (done.room) {
      await this.save();
      this.tell();
    } else if (done.back) {
      this.send(ws, { ...view(this.room, now), you: tag.id });
    }
  }

  async webSocketClose(ws) {
    await this.gone(ws);
  }

  async webSocketError(ws) {
    await this.gone(ws);
  }

  async gone(ws) {
    const id = ws.deserializeAttachment()?.id;
    if (!id || !this.room) return;
    leave(this.room, id, Date.now());
    await this.save();
    this.tell();
  }

  async alarm() {
    if (!this.room) return;
    const now = Date.now();
    if (over(this.room, now)) {
      for (const ws of this.ctx.getWebSockets()) ws.close(4003, 'over');
      this.room = null;
      await this.ctx.storage.deleteAll();
      return;
    }
    // Check-ins are answered without waking the room; it reads them here.
    let changed = false;
    const sockets = new Map();
    for (const ws of this.ctx.getWebSockets()) {
      const id = ws.deserializeAttachment()?.id;
      if (!id) continue;
      sockets.set(id, ws);
      const at = this.ctx.getWebSocketAutoResponseTimestamp(ws);
      if (at && heard(this.room, id, at.getTime())) changed = true;
    }
    for (const id of lost(this.room, now)) {
      const ws = sockets.get(id);
      ws?.serializeAttachment({});
      leave(this.room, id, now, { gone: true });
      ws?.close(4004, 'silent');
      changed = true;
    }
    if (due(this.room, now)) changed = true;
    if (changed) this.tell();
    await this.save();
  }
}

function page() {
  return new Response(
    `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>StreamLah watch party</title>
<style>body{font:16px system-ui;background:#111;color:#eee;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}b{font-size:2.4rem;letter-spacing:.3em;display:block;margin:.6em 0}p{max-width:26em;padding:0 1em;color:#bbb}</style>
<main><h1>Watch party</h1><b id="c"></b><p>In StreamLah, open Settings, then Watch party, and enter this code.</p></main>
<script>const c=location.hash.slice(1).toUpperCase();document.getElementById('c').textContent=/^[A-Z0-9]{6}$/.test(c)?c:''</script>`,
    { headers: { 'content-type': 'text/html; charset=utf-8', 'referrer-policy': 'no-referrer' } },
  );
}
