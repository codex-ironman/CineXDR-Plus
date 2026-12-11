// Against `wrangler dev`: node e2e.mjs http://127.0.0.1:8799
import assert from 'node:assert/strict';
const base = process.argv[2];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const { code, hostKey } = await (await fetch(base + '/v1/rooms', { method: 'POST' })).json();
assert.match(code, /^[A-HJ-NP-Z2-9]{6}$/);
function client(secret, hello = {}) {
  const ws = new WebSocket(base.replace('http', 'ws') + `/v1/rooms/${code}/ws`);
  const c = { ws, room: null, got: [], closed: null, send: (m) => ws.send(JSON.stringify(m)) };
  ws.onmessage = (e) => { if (e.data === '.') return c.got.push('.'); const m = JSON.parse(e.data); c.got.push(m); if (m.t === 'room') c.room = m; };
  ws.onclose = (e) => (c.closed = e.code);
  return new Promise((ok, no) => { ws.onerror = no; ws.onopen = () => { c.send({ t: 'hello', secret, ...hello }); ok(c); }; });
}
const host = await client('host-secret-123456', { hostKey, name: 'Ann' });
await sleep(400);
host.send({ t: 'media', media: { key: 'a', title: 'T' }, pos: 5, ready: true });
const guest = await client('guest-secret-12345');
await sleep(500);
assert.equal(guest.room.host, host.room.you);
assert.notEqual(guest.room.you, host.room.you);
assert.ok(!JSON.stringify(guest.got).includes('host-secret') && !JSON.stringify(guest.got).includes(hostKey));
assert.deepEqual(guest.room.waiting, []); // joined late: holds nobody
assert.ok(guest.room.pos > 5 && guest.room.pos < 7, guest.room.pos);
guest.send({ t: 'state', m: 1, playing: false, pos: 1 });
await sleep(400);
assert.equal(guest.room.playing, true);
// Taking the host's shown id gets nowhere.
const thief = await client(host.room.you.padEnd(16, '0'));
await sleep(400);
assert.notEqual(thief.room.you, thief.room.host);
thief.send({ t: 'bye' });
guest.send({ t: 'ready', m: 1 });
host.send({ t: 'state', m: 1, playing: false, pos: 42 });
guest.send({ t: 'react', e: '🔥' });
guest.send({ t: 'ping', c: 7 });
guest.ws.send('.');
await sleep(500);
assert.equal(guest.room.playing, false);
assert.equal(guest.room.pos, 42);
assert.ok(host.got.some((m) => m.t === 'react' && m.e === '🔥'));
assert.ok(guest.got.some((m) => m.t === 'pong' && m.c === 7 && Math.abs(m.s - Date.now()) < 2000));
assert.ok(guest.got.includes('.'));
assert.equal(guest.room.members.length, 2);
// Dropped and back: the same member, not another.
host.ws.close();
await sleep(400);
assert.equal(guest.room.members.length, 1);
const again = await client('host-secret-123456');
await sleep(400);
assert.equal(again.room.you, again.room.host);
assert.equal(again.room.members.find((m) => m.id === again.room.you).name, 'Ann');
// Chat, to all and to whoever comes late.
guest.send({ t: 'chat', x: 'so good 好看' });
await sleep(400);
assert.equal(again.got.find((m) => m.t === 'chat')?.x, 'so good 好看');
assert.equal(guest.got.find((m) => m.t === 'chat')?.from, guest.room.you);
const late = await client('late-secret-1234567');
await sleep(400);
assert.equal(late.got.find((m) => m.t === 'chats').list.at(-1).x, 'so good 好看');
late.send({ t: 'bye' });
await sleep(400);
// Away, and back.
guest.send({ t: 'away', on: true });
await sleep(300);
assert.equal(again.room.members.find((m) => m.id === guest.room.you).away, true);
guest.send({ t: 'away', on: false });
await sleep(300);
assert.equal(again.room.members.find((m) => m.id === guest.room.you).away, false);
if (process.argv[3] === 'slow') {
  // One goes silent without a word; the other keeps checking in.
  const beat = setInterval(() => again.ws.send('.'), 10_000);
  await sleep(50_000);
  assert.equal(again.room.members.find((m) => m.id === guest.room.you).away, true);
  assert.equal(again.room.members.find((m) => m.id === again.room.you).away, false);
  await sleep(80_000);
  assert.equal(again.room.members.length, 1);
  assert.equal(guest.closed, 4004);
  clearInterval(beat);
  console.log('silence ok');
  process.exit(0);
}
// Unknown rooms, and nonsense.
assert.equal((await fetch(base + '/v1/rooms/QQQQQQ')).status, 404);
assert.equal((await fetch(base + `/v1/rooms/${code}`)).status, 200);
assert.equal((await fetch(base + '/v1/rooms/QQQQQQ/ws', { headers: {} })).status, 426);
again.ws.send('{'); again.ws.send('x'.repeat(40000)); again.send(null);
await sleep(400);
assert.equal(again.closed, null);
again.send({ t: 'bye' });
await sleep(400);
assert.equal(guest.room.host, guest.room.you);
guest.send({ t: 'bye' });
console.log('e2e ok', code);
process.exit(0);
