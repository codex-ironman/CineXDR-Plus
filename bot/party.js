/**
 * Watch party announcements: POST /party from the app puts a card in the Discord server's watch party channel,
 * with the room's code, what it plays, who asks, and a button that opens the party's page.
 *
 * Anyone can ask (the app carries no secret), so what comes is held short: the room must be on the party server,
 * a room is announced at most once in 10 minutes, one address at most 4 times an hour, the words are cut and lose
 * mentions, links and Markdown, and a poster only from the film and anime databases' own hosts.
 * The channel: STREAMLAH_DISCORD_PARTY (a var) when set, else the bot's first text channel called "watch party"
 * (watch-party, 🍿│watch-party…), found once and kept in KV "partyChannel". The bot posts it
 * (STREAMLAH_DISCORD_BOT_TOKEN): it needs to see that channel, send messages and embed links there.
 */
import { REPO, SHORT, GUIDE, esc } from "./telegram.js";

export const PARTY_SERVER = "https://streamlah-party.airroom.workers.dev";
const API = "https://discord.com/api/v10";
const CODE = /^[A-HJ-NP-Z2-9]{6}$/;
/** Where posters of TMDB, AniList, Kitsu, MyAnimeList and IMDb are. */
const POSTERS = /^https:\/\/(image\.tmdb\.org|s4\.anilist\.co|media\.kitsu\.(io|app)|cdn\.myanimelist\.net|m\.media-amazon\.com)\//;
export const ROOM_EVERY = 600; // s
export const ADDRESS_MOST = 4; // an hour

/** Words from the app as plain text: one line, no mentions, links or Markdown, at most [most] characters. */
export function plain(s, most) {
  let t = String(s ?? "").normalize("NFC")
    .replace(/[\u0000-\u001f\u007f\u200b-\u200f\u2028-\u202e\u2060-\u206f\ufeff]/g, " ")
    .replace(/\b(https?:\/\/|www\.)\S+/gi, "")
    .replace(/\b(discord(app)?\.(gg|com)|dsc\.gg)\/\S*/gi, "")
    .replace(/[@#<>*_~`|\\[\]()]/g, "")
    .replace(/\s+/g, " ").trim();
  if ([...t].length > most) t = [...t].slice(0, most - 1).join("").trimEnd() + "…";
  return t;
}

export const pretty = (code) => code.slice(0, 3) + " " + code.slice(3);
/** The party's page here: it opens StreamLah in the party (streamlah://party?code=…), as chat apps don't make that a link. */
export const link = (code) => `https://${SHORT}/party/${code}`;
export const deep = (code) => `streamlah://party?code=${code}`;

/** GET /party/<code>: the code, a button that opens the app in the party, and where to get it; with a preview for chat apps. */
export function page(raw) {
  const code = String(raw || "").toUpperCase().replace(/[\s-]/g, "");
  if (!CODE.test(code)) return null;
  const title = "Join my watch party on StreamLah";
  const says = `Code ${pretty(code)}. Each of you plays it from your own sources, in step, with chat.`;
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title>
<meta property="og:title" content="${esc(title)}"><meta property="og:description" content="${esc(says)}"><meta property="og:site_name" content="StreamLah">
<meta property="og:image" content="https://raw.githubusercontent.com/${REPO}/main/brand/icon-1024.png"><meta name="theme-color" content="#c6f04e">
<style>body{font:16px system-ui,sans-serif;background:#0b0c0f;color:#f3efe6;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}
main{padding:24px;max-width:28em}h1{font-size:1.5rem;margin:0 0 .4em}.c{font-size:2.6rem;font-weight:700;letter-spacing:.25em;margin:.4em 0 .6em}
a.b{display:inline-block;background:#c6f04e;color:#0b0c0f;font-weight:600;text-decoration:none;padding:14px 26px;border-radius:26px}
p{color:#a7a9b0;line-height:1.5}p a{color:#c6f04e}</style>
<main><h1>🍿 Watch party</h1><div class="c">${pretty(code)}</div>
<a class="b" href="${deep(code)}">Open in StreamLah</a>
<p>No StreamLah yet? <a href="${GUIDE}">Get it here</a>, then open this page again.<br>In StreamLah you can also enter the code under Settings → Watch party.</p></main></html>`;
}

/** What the app sent, held to what may be posted; or the reason it can't be. */
export function asked(o) {
  const code = String(o?.code ?? "").toUpperCase().replace(/[\s-]/g, "");
  if (!CODE.test(code)) return { error: "code" };
  const name = plain(o.name, 32) || "Someone";
  const title = plain(o.title, 100);
  const episode = plain(o.episode, 60);
  const poster = typeof o.poster === "string" && POSTERS.test(o.poster) && o.poster.length < 400 ? o.poster : null;
  return { code, name, title, episode, poster };
}

/** The card: who, what, the code, and a button to its page. */
export function card(a) {
  const what = a.title ? (a.episode ? `${a.title} · ${a.episode}` : a.title) : null;
  const embed = {
    color: 0xc6f04e,
    title: what ? `🍿 ${a.name} is watching ${what}` : `🍿 ${a.name} started a watch party`,
    description: `Code **${pretty(a.code)}**\nPress Open the party, or in StreamLah: Settings → Watch party, enter the code. Each of you plays it from your own sources.`,
    footer: { text: "StreamLah watch party" },
    timestamp: new Date().toISOString(),
  };
  if (embed.title.length > 256) embed.title = embed.title.slice(0, 255) + "…";
  if (a.poster) embed.thumbnail = { url: a.poster };
  return {
    embeds: [embed],
    components: [{ type: 1, components: [{ type: 2, style: 5, label: "Open the party", url: link(a.code) }] }],
    allowed_mentions: { parse: [] },
  };
}

const bot = (env, path, init = {}) => fetch(API + path, {
  ...init,
  headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}`, "content-type": "application/json", "user-agent": `DiscordBot (https://github.com/${REPO}, 1)`, ...(init.headers || {}) },
});

/** The watch party channel: set, kept, or found among the bot's servers' text channels. */
export async function channel(env) {
  if (env.STREAMLAH_DISCORD_PARTY) return env.STREAMLAH_DISCORD_PARTY;
  const kept = await env.STATE.get("partyChannel");
  if (kept) return kept;
  const guilds = await bot(env, "/users/@me/guilds").then((r) => (r.ok ? r.json() : []));
  for (const g of guilds) {
    const all = await bot(env, `/guilds/${g.id}/channels`).then((r) => (r.ok ? r.json() : []));
    const c = all.filter((c) => c.type === 0 || c.type === 5).sort((a, b) => (a.position ?? 0) - (b.position ?? 0)).find((c) => /watch[\s_-]*part/i.test(c.name || ""));
    if (c) { await env.STATE.put("partyChannel", c.id); return c.id; }
  }
  return null;
}

/** POST /party: { code, name, title?, episode?, poster? } → { ok } or { error: code | gone | soon | many | discord }. */
/** Whether the room is open: asked through the binding to the party worker (PARTY), as one worker can't fetch another's workers.dev address on the same account (Cloudflare's error 1042, a 404). */
const roomOpen = (env) => (code) => { const u = `${PARTY_SERVER}/v1/rooms/${code}`; return (env.PARTY ? env.PARTY.fetch(u) : fetch(u)).then((r) => r.status); };

export async function party(env, req, roomThere = roomOpen(env)) {
  const a = asked(await req.json().catch(() => null));
  if (a.error) return { status: 400, body: a };
  const ip = req.headers.get("cf-connecting-ip") || "?";
  const roomKey = `party:room:${a.code}`, ipKey = `party:ip:${ip}`;
  if (await env.STATE.get(roomKey)) return { status: 429, body: { error: "soon" } };
  const times = Number(await env.STATE.get(ipKey)) || 0;
  if (times >= ADDRESS_MOST) return { status: 429, body: { error: "many" } };
  const there = await roomThere(a.code).catch(() => 0);
  if (there === 404) return { status: 404, body: { error: "gone" } };
  if (there !== 200) return { status: 502, body: { error: "discord" } };
  const ch = env.STREAMLAH_DISCORD_BOT_TOKEN && await channel(env).catch(() => null);
  if (!ch) return { status: 502, body: { error: "discord" } };
  const r = await bot(env, `/channels/${ch}/messages`, { method: "POST", body: JSON.stringify(card(a)) });
  if (!r.ok) {
    console.log("party", r.status, (await r.text()).slice(0, 300));
    // A channel taken away or closed to the bot: found again next time.
    if (r.status === 403 || r.status === 404) await env.STATE.delete("partyChannel");
    return { status: 502, body: { error: "discord" } };
  }
  await env.STATE.put(roomKey, "1", { expirationTtl: ROOM_EVERY });
  await env.STATE.put(ipKey, String(times + 1), { expirationTtl: 3600 });
  return { status: 200, body: { ok: true } };
}
