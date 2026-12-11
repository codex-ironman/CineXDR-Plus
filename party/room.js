// A watch party's rules, free of Cloudflare so they can be tested alone.
//
// A room holds what is playing and how: whether it runs, and where it was at
// a moment of the server's clock. Nobody streams to anybody: each member plays
// the title from their own source and follows this.
//
// Members who are loading or stalled hold the others ("waiting"), but not for
// longer than HOLD_MS, not the first time they load (someone joining late
// catches up without stopping everyone), not from the background, and not more
// than MAX_HOLDS times in HOLDS_WITHIN_MS.
//
// Devices check in every 15 seconds. One that stops is first away, then out.

export const MAX_MEMBERS = 10;
export const HOLD_MS = 30_000;
export const MAX_HOLDS = 3;
export const HOLDS_WITHIN_MS = 5 * 60_000;
export const SILENT_MS = 45_000;
export const GONE_MS = 2 * 60_000;
export const HOST_AWAY_MS = 60_000;
export const EMPTY_MS = 10 * 60_000;
export const LIFE_MS = 12 * 60 * 60_000;
export const MAX_LENGTH = 100_000;
export const KEEP_CHATS = 50;
export const MAX_CHAT = 120;
export const CHATS_IN = 5;
export const CHATS_WITHIN_MS = 10_000;
const MAX_MEDIA = 24 * 1024;
const REACTIONS = new Set(['❤️', '😂', '😮', '😢', '👏', '🔥', '👍', '👀']);

const finite = (n) => typeof n === 'number' && Number.isFinite(n);
// What may be shown over other people's video: one line, no control or
// direction-changing characters, and no heap of marks on one letter.
export function chatText(s) {
  if (typeof s !== 'string') return '';
  const line = s
    .normalize('NFC')
    .replace(/[\p{Cc}\u200e\u200f\u202a-\u202e\u2066-\u2069\u2028\u2029]/gu, ' ')
    .replace(/(\p{M})\p{M}{3,}/gu, '$1')
    .replace(/\s+/gu, ' ')
    .trim();
  return [...line].slice(0, MAX_CHAT).join('');
}

const text = (s, max) => (typeof s === 'string' ? s.trim().slice(0, max) : '');

export function newRoom(hostKey, now) {
  return {
    hostKey,
    host: null, // the host's member id
    hostGoneAt: null,
    everyone: false, // whether guests control playback too
    media: null,
    cut: null, // which video of [media] the host has, for the others to have the same
    m: 0, // counts media, so a late "ready" for the last one isn't taken for this one
    playing: false,
    pos: 0, // seconds, at [at]
    at: now,
    seq: 0,
    members: {}, // id -> { name, avatar, online, ready, joined, seen, away, silent, slow, holds }
    waiting: {}, // id -> since
    chats: [], // the last few, for whoever joins late
    chatN: 0,
    createdAt: now,
    emptyAt: now,
  };
}

const holding = (room) => Object.keys(room.waiting).length > 0;

export function positionAt(room, now) {
  return room.playing && !holding(room) ? room.pos + Math.max(0, now - room.at) / 1000 : room.pos;
}

// Moves the room's clock up to now; call it before changing what drives it.
function settle(room, now) {
  room.pos = positionAt(room, now);
  room.at = now;
}

export function view(room, now) {
  return {
    t: 'room',
    seq: room.seq,
    host: room.host,
    everyone: room.everyone,
    hostIdle: hostIdle(room),
    media: room.media,
    cut: room.cut ?? null,
    m: room.m,
    playing: room.playing,
    pos: positionAt(room, now),
    at: now,
    waiting: Object.keys(room.waiting),
    members: Object.entries(room.members)
      .filter(([, p]) => p.online)
      .map(([id, p]) => ({ id, name: p.name, avatar: p.avatar, ready: p.ready, away: isAway(p), slow: p.slow === true, watching: p.watching !== false })),
  };
}

const isAway = (p) => p.away === true || p.silent === true;

const online = (room) => Object.entries(room.members).filter(([, p]) => p.online);

/** Returns an error code, or null once in. */
export function join(room, id, hello, now) {
  // Put out by the host: not again with this code.
  if (room.removed?.[id]) return 'removed';
  const known = room.members[id];
  if (!known?.online && online(room).length >= MAX_MEMBERS) return 'full';
  const asHost = text(hello.hostKey, 64) !== '' && hello.hostKey === room.hostKey;
  const n = Object.keys(room.members).length + 1;
  room.members[id] = {
    name: text(hello.name, 30) || known?.name || `Guest ${n}`,
    avatar: Number.isInteger(hello.avatar) ? hello.avatar : known?.avatar ?? 0,
    online: true,
    ready: false,
    joined: known?.joined ?? now,
    seen: now,
    away: false,
    silent: false,
    slow: known?.slow ?? false,
    holds: known?.holds ?? [],
    chatted: known?.chatted ?? [],
  };
  // The key makes the first host, and the same one again after a restart, but
  // takes nothing back from whoever has taken over since.
  if (room.host === id || (asHost && room.host === null)) {
    room.host = id;
    room.hostGoneAt = null;
  }
  room.emptyAt = null;
  room.seq++;
  return null;
}

export function leave(room, id, now, { gone = false } = {}) {
  const p = room.members[id];
  if (!p) return;
  settle(room, now);
  delete room.waiting[id];
  if (gone) delete room.members[id];
  else p.online = false;
  if (room.host === id) {
    // Back within a minute (a dropped connection) and still the host.
    room.hostGoneAt = gone ? now - HOST_AWAY_MS : now;
  }
  if (online(room).length === 0) room.emptyAt = now;
  room.seq++;
  due(room, now);
}

// Nobody at the controls: the host isn't there, or not at the video.
export function hostIdle(room) {
  const host = room.members[room.host];
  return room.media !== null && (!host?.online || host.watching === false || isAway(host));
}

const mayControl = (room, id) => room.host === id || room.everyone || hostIdle(room);

/**
 * Takes one message. Returns what to do: { room: true } to send everyone the
 * room, { back: true } to send it to the sender alone, { react } to pass on.
 */
export function take(room, id, msg, now) {
  const me = room.members[id];
  if (!me?.online || typeof msg !== 'object' || msg === null) return {};
  switch (msg.t) {
    case 'state': {
      if (!mayControl(room, id)) return { back: true };
      if (msg.m !== room.m) return { back: true }; // About what was on before.
      settle(room, now);
      if (typeof msg.playing === 'boolean') room.playing = msg.playing;
      if (finite(msg.pos) && msg.pos >= 0) room.pos = msg.pos;
      room.seq++;
      return { room: true };
    }
    case 'media': {
      if (!mayControl(room, id)) return { back: true };
      const media = msg.media;
      if (typeof media !== 'object' || media === null) return {};
      if (JSON.stringify(media).length > MAX_MEDIA) return { error: 'big' };
      if (typeof media.key !== 'string') return {};
      // Several reach an episode's end together, and all say so.
      if (room.media?.key === media.key) return { back: true };
      settle(room, now);
      room.media = media;
      room.cut = null;
      room.m++;
      room.pos = finite(msg.pos) && msg.pos >= 0 ? msg.pos : 0;
      room.playing = msg.playing !== false;
      room.waiting = {};
      for (const [mid, p] of online(room)) {
        // The one who changed it may have it running already.
        p.ready = mid === id && msg.ready === true;
        // Nobody waits for someone who isn't there to watch.
        if (!p.ready && !isAway(p) && p.watching !== false) room.waiting[mid] = now;
      }
      room.seq++;
      return { room: true };
    }
    case 'cut': {
      if (room.host !== id || msg.m !== room.m) return {};
      if (!finite(msg.length) || msg.length <= 0 || msg.length > MAX_LENGTH) return {};
      const cut = { stream: text(msg.stream, 80), length: msg.length };
      if (room.cut?.stream === cut.stream && room.cut.length === cut.length) return {};
      room.cut = cut;
      room.seq++;
      return { room: true };
    }
    case 'ready': {
      if (msg.m !== room.m) return {};
      const held = id in room.waiting;
      if (me.ready && !held) return {};
      settle(room, now);
      me.ready = true;
      delete room.waiting[id];
      room.seq++;
      return { room: true };
    }
    case 'wait': {
      // Only someone who had it playing: a joiner catches up by themselves.
      if (msg.m !== room.m || !me.ready || id in room.waiting || isAway(me)) return {};
      me.holds = me.holds.filter((at) => now - at < HOLDS_WITHIN_MS);
      if (me.holds.length >= MAX_HOLDS) {
        // Again and again: from here they catch up without stopping the rest.
        me.ready = false;
        me.slow = true;
        room.seq++;
        return { room: true };
      }
      me.holds.push(now);
      me.slow = false;
      settle(room, now);
      room.waiting[id] = now;
      room.seq++;
      return { room: true };
    }
    case 'away': {
      if (typeof msg.on !== 'boolean' || me.away === msg.on) return {};
      settle(room, now);
      me.away = msg.on;
      if (msg.on) {
        delete room.waiting[id];
        me.ready = false;
      }
      room.seq++;
      return { room: true };
    }
    case 'watching': {
      // Left the player, or came back to it. What plays goes on for the rest.
      if (typeof msg.on !== 'boolean' || (me.watching !== false) === msg.on) return {};
      settle(room, now);
      me.watching = msg.on;
      if (!msg.on) {
        delete room.waiting[id];
        me.ready = false;
      }
      room.seq++;
      return { room: true };
    }
    case 'control': {
      if (room.host !== id || typeof msg.everyone !== 'boolean') return { back: true };
      room.everyone = msg.everyone;
      room.seq++;
      return { room: true };
    }
    case 'chat': {
      const x = chatText(msg.x);
      if (x === '') return {};
      me.chatted = (me.chatted ?? []).filter((at) => now - at < CHATS_WITHIN_MS);
      if (me.chatted.length >= CHATS_IN) return { error: 'fast' };
      me.chatted.push(now);
      const chat = { n: ++room.chatN, from: id, name: me.name, avatar: me.avatar, x, at: now };
      room.chats.push(chat);
      if (room.chats.length > KEEP_CHATS) room.chats.splice(0, room.chats.length - KEEP_CHATS);
      return { chat: { t: 'chat', ...chat } };
    }
    case 'react':
      return REACTIONS.has(msg.e) ? { react: { t: 'react', from: id, e: msg.e } } : {};
    // The host puts someone out, for good: they can't come back with this code.
    case 'kick': {
      const who = typeof msg.id === 'string' ? msg.id : '';
      if (room.host !== id || who === id || !room.members[who]) return {};
      leave(room, who, now, { gone: true });
      room.removed = { ...(room.removed ?? {}), [who]: true };
      return { room: true, kick: who };
    }
    default:
      return {};
  }
}

/** A device checked in at [at]. Returns whether that changes what others see. */
export function heard(room, id, at) {
  const p = room.members[id];
  if (!p || !(at > p.seen)) return false;
  p.seen = at;
  if (!p.silent) return false;
  p.silent = false;
  room.seq++;
  return true;
}

/** Those to put out: nothing heard from them for too long. */
export function lost(room, now) {
  return online(room).filter(([, p]) => now - p.seen >= GONE_MS).map(([id]) => id);
}

/** Does what time alone brings. Returns whether anything changed. */
export function due(room, now) {
  let changed = false;
  for (const [id, p] of online(room)) {
    if (p.silent || now - p.seen < SILENT_MS) continue;
    settle(room, now);
    p.silent = true;
    p.ready = false;
    delete room.waiting[id];
    changed = true;
  }
  for (const [id, since] of Object.entries(room.waiting)) {
    if (now - since < HOLD_MS) continue;
    settle(room, now);
    delete room.waiting[id];
    // Catches up like a joiner, and can't hold everyone again until it has.
    if (room.members[id]) room.members[id].ready = false;
    changed = true;
  }
  if (room.hostGoneAt !== null && now - room.hostGoneAt >= HOST_AWAY_MS) {
    const next = online(room).sort((a, b) => a[1].joined - b[1].joined)[0];
    if (next) {
      room.host = next[0];
      room.hostGoneAt = null;
      changed = true;
    }
  }
  if (changed) room.seq++;
  return changed;
}

/** Whether the room is finished with. */
export function over(room, now) {
  if (now - room.createdAt >= LIFE_MS) return true;
  return room.emptyAt !== null && now - room.emptyAt >= EMPTY_MS;
}

/** When [due] or [over] next has something to do. */
export function nextDue(room) {
  const times = [room.createdAt + LIFE_MS];
  for (const since of Object.values(room.waiting)) times.push(since + HOLD_MS);
  if (room.hostGoneAt !== null && online(room).length > 0) times.push(room.hostGoneAt + HOST_AWAY_MS);
  for (const [, p] of online(room)) times.push(p.seen + (p.silent ? GONE_MS : SILENT_MS));
  if (room.emptyAt !== null) times.push(room.emptyAt + EMPTY_MS);
  return Math.min(...times);
}
