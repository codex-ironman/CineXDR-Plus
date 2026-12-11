// Skip times people mark in StreamLah's player, sent on to IntroDB with StreamLah's own key (the secret INTRODB_KEY,
// `npx wrangler secret put INTRODB_KEY`), so nobody needs an IntroDB account of their own. The key never reaches the apps.
// IntroDB allows the account 100 a hour (1,200 when verified): each address may send a few, and all of them together
// stay under it. Anime goes to AniSkip straight from the app, which needs no key; a person's own IntroDB key, too.

export const PER_ADDRESS = 12; // an hour
export const ALL = 90; // an hour, under IntroDB's 100
const HOUR = 60 * 60 * 1000;

// IntroDB's own limits, in seconds (https://api.introdb.app/submitting/): what it would turn away isn't sent.
const LONGEST = { intro: 300, recap: 480, outro: 900 };

/** What is sent on, or why not: only what IntroDB takes, nothing else of the request. */
export function introDbBody(b) {
  if (!b || typeof b !== 'object') return { error: 'bad json' };
  const type = b.segment_type;
  if (!(type in LONGEST)) return { error: 'segment_type' };
  if (typeof b.imdb_id !== 'string' || !/^tt\d{7,9}$/.test(b.imdb_id)) return { error: 'imdb_id' };
  const start = Number(b.start_sec), end = Number(b.end_sec);
  if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || end - start < 5 || end - start > LONGEST[type]) return { error: 'length' };
  const out = { segment_type: type, imdb_id: b.imdb_id, start_sec: Math.round(start * 10) / 10, end_sec: Math.round(end * 10) / 10 };
  if (b.is_movie === true) out.is_movie = true;
  else {
    const season = Number(b.season), episode = Number(b.episode);
    if (!Number.isInteger(season) || !Number.isInteger(episode) || season < 1 || episode < 1 || season > 999 || episode > 9999) return { error: 'episode' };
    out.season = season; out.episode = episode;
  }
  return { body: out };
}

/** Who sent it, as no more than a hash of the address and the hour: nothing that names them is kept. */
async function who(request, hour) {
  const ip = request.headers.get('cf-connecting-ip') || 'unknown';
  const d = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(`skips|${hour}|${ip}`));
  return [...new Uint8Array(d)].slice(0, 12).map((b) => b.toString(16).padStart(2, '0')).join('');
}

const answer = (body, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });

/** POST /v1/introdb from the app: checked, counted, then sent to IntroDB with StreamLah's key. Its answer comes back as it is. */
export async function introDb(request, env, send = fetch) {
  if (request.headers.get('x-app') !== 'streamlah') return answer({ error: 'app' }, 403);
  if (!env.INTRODB_KEY) return answer({ error: 'off' }, 503);
  let raw;
  try { raw = await request.json(); } catch { return answer({ error: 'bad json' }, 400); }
  const { body, error } = introDbBody(raw);
  if (error) return answer({ error }, 400);
  const now = Date.now(), hour = Math.floor(now / HOUR), me = await who(request, hour);
  const counts = await env.DB.prepare('SELECT COUNT(*) AS everyone, SUM(who = ?) AS mine FROM skip_sends WHERE at > ?').bind(me, now - HOUR).first();
  if ((counts?.mine || 0) >= PER_ADDRESS) return answer({ error: 'too many', scope: 'you' }, 429);
  if ((counts?.everyone || 0) >= ALL) return answer({ error: 'too many', scope: 'all' }, 429);
  await env.DB.prepare('INSERT INTO skip_sends (who, at) VALUES (?, ?)').bind(me, now).run();
  const r = await send('https://api.introdb.app/submit', {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-api-key': env.INTRODB_KEY, 'user-agent': 'StreamLah' },
    body: JSON.stringify(body),
  });
  const text = await r.text();
  // Its own key's trouble is StreamLah's, not the person's.
  if (r.status === 401 || r.status === 403) return answer({ error: 'off' }, 503);
  return new Response(text, { status: r.status, headers: { 'content-type': 'application/json' } });
}

/** Once a day: what was counted is let go after a day. */
export const forgetSends = (env) => env.DB.prepare('DELETE FROM skip_sends WHERE at < ?').bind(Date.now() - 24 * HOUR).run();
