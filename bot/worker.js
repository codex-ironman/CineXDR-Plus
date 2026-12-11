/**
 * StreamLah Assistant: announces each new StreamLah release (github.com/Latrixz/streamlah) once, in the
 * StreamLah Telegram group and on Discord, and answers /install and /help in Telegram.
 *
 * Every 20 minutes (cron) it looks at the latest release; a tag it hasn't announced is posted, then
 * remembered in KV (STATE, key "lastTag"). The very first run only remembers what is there.
 * POST /announce (Authorization: Bearer ADMIN_TOKEN) posts the latest now; ?force=1 posts it again;
 * ?only=discord posts Discord's again in place of the one there (Telegram's left as it is).
 * GET /preview (same token) shows what would be posted, and posts nothing.
 * GET /read?channel=<id> (same token) reads a channel or thread back, oldest first.
 * Secrets: STREAMLAH_BOT_TOKEN, STREAMLAH_DISCORD_WEBHOOK, ADMIN_TOKEN; for a pinned post on Discord,
 * STREAMLAH_DISCORD_BOT_TOKEN and STREAMLAH_DISCORD_CHANNEL instead of the webhook;
 * STREAMLAH_DISCORD_BUGS (a var) is the bug channel the post points at. Nothing about SkyStream comes here.
 * In Discord, /issues lists that channel's posts not tagged done (discord.js).
 * POST /party, from the app, announces a watch party in the server's watch party channel (party.js).
 */
import { REPO, PAGE, GUIDE, SHORT, esc, latest, latestTag, linkOf, tg, hookSecret, update } from "./telegram.js";
import { interaction, register } from "./discord.js";
import { party, page } from "./party.js";
const CHAT = "@streamlah";
const ICON = `https://raw.githubusercontent.com/${REPO}/main/brand/icon-1024.png`;

/** A section of the notes ("New", "Fixed"), at most [most] points, as plain lines with **bold** kept. */
export function points(body, heading = "new", most = 12) {
  const lines = String(body || "").split(/\r?\n/);
  const start = lines.findIndex((l) => new RegExp(`^\\*\\*${heading}\\*\\*$`, "i").test(l.trim()));
  if (start < 0 && heading !== "new") return [];
  const out = [];
  for (const raw of lines.slice(start >= 0 ? start + 1 : 0)) {
    const l = raw.trim();
    if (!l) continue;
    if (/^\*\*.+\*\*$/.test(l) && out.length) break;
    if (!/^[-*] /.test(l)) continue;
    out.push(l.slice(2));
    if (out.length >= most) break;
  }
  return out;
}

/** An emoji for a point, by what its bold start is about; the first that matches. */
const EMOJI = [
  [/picture in picture/, "🖼️"], [/(mac|windows|linux).*(mac|windows|linux)|computer/, "💻"], [/linux|flatpak|appimage/, "🐧"],
  [/watch party/, "🍿"], [/windows/, "🪟"], [/\bmac/, "🍎"], [/iphone|ipad/, "📱"], [/\btv\b/, "📺"], [/android/, "🤖"],
  [/phone/, "📱"], [/subtitle/, "💬"], [/player|playback|video/, "▶️"], [/sync|profile/, "🔄"], [/download/, "⬇️"],
  [/import/, "📥"], [/check/, "✅"], [/setting/, "⚙️"], [/search|explore/, "🔍"], [/track|trakt|simkl|anilist/, "📊"],
  [/language|translat/, "🌐"], [/add all|\badd\b(?!-)/, "➕"], [/nuvio|scraper|extension|source|stremio/, "🧩"],
];
export function emojiOf(point, otherwise) {
  const head = (point.match(/^\*\*(.+?)\*\*/)?.[1] || point).toLowerCase();
  return EMOJI.find(([re]) => re.test(head))?.[1] || otherwise;
}

/** A point cut to its bold start and first sentence, as a line of the post. */
const line = (p, otherwise) => `${emojiOf(p, otherwise)} ${p.replace(/^(\*\*[^*]+\*\*[^.]*?\.)\s.*$/, "$1").replace(/\.$/, "")}`;

const LIMIT = 2000;
/**
 * Discord's post, plain as one written by hand: what's new and fixed, a line each, the download and where bugs go.
 * Every point goes: what doesn't fit in one message (2000 characters) goes on in the next, cut between sections,
 * or between lines as "(continued)" where a section is longer than one.
 */
export function post(rel, bugs) {
  const name = /^streamlah/i.test(rel.name || "") ? rel.name : `StreamLah ${rel.tag_name.replace(/^v/, "")}`;
  const intro = String(rel.body || "").split(/\r?\n\r?\n/)[0].trim();
  const [lead, ...after] = intro.split(/(?<=[.!])\s+(?=Already)/);
  const blocks = [[`🎉 **${name} is out!**`, "", lead].join("\n")];
  for (const [title, ps, otherwise] of [["✨ **New**", points(rel.body, "new", Infinity), "🔹"], ["🔧 **Fixed**", points(rel.body, "fixed", Infinity), "🔧"]])
    if (ps.length) blocks.push([title, ...ps.map((p) => line(p, otherwise).slice(0, LIMIT - title.length - 20))].join("\n"));
  blocks.push(["⬇️ **Download**", `<${rel.html_url}>`, ...(after.length ? ["", after.join(" ")] : []), ...(bugs ? ["", `Found a bug? Post it in <#${bugs}> 🐞`] : [])].join("\n"));
  const out = []; let cur = "";
  for (const b of blocks) {
    const add = cur ? cur + "\n\n" + b : b;
    if (add.length <= LIMIT) { cur = add; continue; }
    if (b.length <= LIMIT) { out.push(cur); cur = b; continue; }
    // A section longer than a message: it fills this one and goes on in the next, between its lines.
    const [head, ...rest] = b.split("\n");
    if (cur && (cur + "\n\n" + head).length > LIMIT) { out.push(cur); cur = ""; }
    cur = cur ? cur + "\n\n" + head : head; const sep = "\n";
    for (const l of rest) {
      if ((cur + sep + l).length > LIMIT) { out.push(cur); cur = `${head} (continued)\n${l}`; } else cur += sep + l;
    }
  }
  if (cur) out.push(cur);
  return out;
}

/** What goes out for a release: Telegram's message and album, Discord's post (bugs: the bug channel's id, to point at it). */
export function messages(rel, bugs) {
  const v = rel.tag_name.replace(/^v/, "");
  const new_ = points(rel.body);
  const shots = (rel.assets || []).filter((x) => /^screenshot.*\.(png|jpe?g)$/i.test(x.name)).sort((x, y) => x.name.localeCompare(y.name)).slice(0, 10);
  const telegram = {
    text: [`🎬 <b>StreamLah ${esc(v)}</b> is out`, "", ...new_.map((p) => "• " + esc(p).replace(/\*\*(.+?)\*\*/g, "<b>$1</b>").replace(/`([^`]+)`/g, "<code>$1</code>")), "",
      "Already have StreamLah? It offers the update by itself (Android, Mac, Windows, Linux). New here? Tap Download, or send /install."].join("\n"),
    buttons: [[{ text: "⬇️ Download StreamLah", url: rel.html_url }], [{ text: "🛠 How to install or update", url: GUIDE }], [{ text: "📖 What it does", url: PAGE + "#readme" }]],
    album: shots.map((x) => x.browser_download_url),
  };
  const discord = { username: "StreamLah", avatar_url: ICON, contents: post(rel, bugs), allowed_mentions: { parse: [] } };
  return { tag: rel.tag_name, telegram, discord };
}

/**
 * Discord's post, one message or several in order. With the bot (STREAMLAH_DISCORD_BOT_TOKEN and the channel's id in
 * STREAMLAH_DISCORD_CHANNEL) its first message is pinned, and the bot's older pins there are taken down, so the newest
 * release is the one pinned; posted again (again), the bot's earlier post of the same release is taken away first.
 * Without them it goes through the webhook, which can't pin.
 */
export async function toDiscord(env, card, again = false) {
  const bot = env.STREAMLAH_DISCORD_BOT_TOKEN, ch = env.STREAMLAH_DISCORD_CHANNEL;
  if (!bot || !ch) {
    if (!env.STREAMLAH_DISCORD_WEBHOOK) return false;
    for (const content of card.contents) {
      const r = await fetch(env.STREAMLAH_DISCORD_WEBHOOK, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ username: card.username, avatar_url: card.avatar_url, content, allowed_mentions: card.allowed_mentions }) });
      if (!r.ok) return false;
    }
    return true;
  }
  const api = (path, method = "GET", body) => fetch(`https://discord.com/api/v10/channels/${ch}${path}`, {
    method,
    headers: { authorization: `Bot ${bot}`, "content-type": "application/json", "user-agent": `DiscordBot (https://github.com/${REPO}, 1)` },
    body: body && JSON.stringify(body),
  });
  const first = card.contents[0].split("\n")[0];
  if (again) {
    // The bot's own messages of this release, from its first line on (the latest 50 are enough: it posts nothing else there).
    const recent = await api("/messages?limit=50").then((r) => (r.ok ? r.json() : [])).catch(() => []);
    const me = recent.find((x) => x.content?.split("\n")[0] === first);
    if (me) for (const x of recent) if (x.author?.id === me.author.id && BigInt(x.id) >= BigInt(me.id)) await api(`/messages/${x.id}`, "DELETE").catch(() => {});
  }
  let msg;
  for (const content of card.contents) {
    const sent = await api("/messages", "POST", { content, allowed_mentions: card.allowed_mentions });
    if (!sent.ok) return false;
    msg ??= await sent.json();
  }
  const pins = await api("/pins").then((r) => (r.ok ? r.json() : [])).catch(() => []);
  for (const p of pins) if (p.author?.id === msg.author.id && p.id !== msg.id) await api(`/pins/${p.id}`, "DELETE").catch(() => {});
  await api(`/pins/${msg.id}`, "PUT").catch(() => {});
  return true;
}

export async function announce(env, { force = false, only = null } = {}) {
  const rel = await latest();
  if (!rel?.tag_name) return { ok: false, error: "GitHub didn't say (no release, or its limit): tried again next time" };
  const last = await env.STATE.get("lastTag");
  if (!force) {
    if (last === rel.tag_name) return { ok: true, skipped: "already announced " + last };
    if (!last) { await env.STATE.put("lastTag", rel.tag_name); return { ok: true, skipped: "first run: remembered " + rel.tag_name }; }
  }
  const m = messages(rel, env.STREAMLAH_DISCORD_BUGS);
  // Discord's post again (?only=discord): the one there is taken away and posted whole; Telegram left as it is.
  if (only === "discord") return { ok: await toDiscord(env, m.discord, true).catch(() => false), tag: rel.tag_name };
  if (m.telegram.album.length > 1) await tg(env, "sendMediaGroup", { chat_id: CHAT, media: m.telegram.album.map((u) => ({ type: "photo", media: u })) });
  else if (m.telegram.album.length === 1) await tg(env, "sendPhoto", { chat_id: CHAT, photo: m.telegram.album[0] });
  const t = await tg(env, "sendMessage", { chat_id: CHAT, text: m.telegram.text, parse_mode: "HTML", disable_web_page_preview: true, reply_markup: { inline_keyboard: m.telegram.buttons } });
  const d = await toDiscord(env, m.discord).catch(() => false);
  if (t.ok || d) await env.STATE.put("lastTag", rel.tag_name);
  return { ok: !!t.ok && d, telegram: !!t.ok, discord: d, tag: rel.tag_name };
}

const allowed = (req, env) => env.ADMIN_TOKEN && req.headers.get("authorization") === `Bearer ${env.ADMIN_TOKEN}`;

export default {
  async scheduled(_e, env, ctx) {
    ctx.waitUntil(announce(env).then((r) => console.log(JSON.stringify(r))));
    // /issues in Discord, set up by itself the first time (what happened is kept in KV "discordReady").
    if (!await env.STATE.get("discordReady")) ctx.waitUntil(register(env, `https://${SHORT}`).catch((e) => ({ ok: false, error: e.message })).then((r) => (r.ok || /already sends/.test(r.error || "")) ? env.STATE.put("discordReady", JSON.stringify({ ...r, at: new Date().toISOString() })) : console.log("discord", JSON.stringify(r))));
  },
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    const json = (o, s = 200) => new Response(JSON.stringify(o, null, 2), { status: s, headers: { "content-type": "application/json" } });
    // Telegram's updates come with the secret set by setWebhook.
    if (url.pathname === "/telegram" && req.method === "POST") {
      if (req.headers.get("x-telegram-bot-api-secret-token") !== await hookSecret(env)) return new Response("no", { status: 403 });
      // Always 200: anything else makes Telegram send the same update again.
      await update(env, await req.json().catch(() => ({}))).catch((e) => console.log("telegram", e?.message));
      return new Response("ok");
    }
    // Discord's commands (/issues), signed by Discord; and putting them there (once, after deploying).
    if (url.pathname === "/discord" && req.method === "POST") return interaction(env, req, ctx);
    if (url.pathname === "/discord/register" && req.method === "POST") return allowed(req, env) ? json(await register(env, url.origin)) : json({ error: "no" }, 403);
    // A watch party announced in the Discord server's watch party channel, from the app (party.js).
    if (url.pathname === "/party" && req.method === "POST") { const r = await party(env, req); return json(r.body, r.status); }
    // A party's page, from a shared invite: opens the app in the party.
    if (url.pathname.startsWith("/party/") && req.method === "GET") { const html = page(url.pathname.slice(7)); return html ? new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } }) : new Response("No such party code", { status: 404 }); }
    // Short links to the newest file for a device, e.g. /tv for the Downloader app on a TV.
    const short = { "/android": "android", "/tv": "tv", "/android32": "tv", "/mac": "mac", "/windows": "windows", "/linux": "linux", "/linux-arm": "linuxArm", "/flatpak": "flatpak", "/flatpak-arm": "flatpakArm", "/iphone": "iphone" }[url.pathname.replace(/\/$/, "")];
    if (short) {
      const to = linkOf(await latestTag(), short);
      return Response.redirect(to, 302);
    }
    if (url.pathname === "/install") return Response.redirect(GUIDE, 302);
    // Points the bot's Telegram updates here (once, after deploying).
    if (url.pathname === "/hook" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      return json(await tg(env, "setWebhook", { url: `${url.origin}/telegram`, secret_token: await hookSecret(env), allowed_updates: ["message", "callback_query", "chat_member"] }));
    }
    // A thread or channel read back, oldest first (same token): a bug's conversation, for whoever works on it.
    if (url.pathname === "/read" && req.method === "GET") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const ch = (url.searchParams.get("channel") || "").replace(/\D/g, "");
      if (!ch) return json({ error: "channel" }, 400);
      const call = (path) => fetch(`https://discord.com/api/v10${path}`, { headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}` } });
      const info = await call(`/channels/${ch}`).then((r) => r.json()).catch(() => null);
      const r = await call(`/channels/${ch}/messages?limit=100`);
      if (!r.ok) return json({ error: r.status, why: await r.text() }, 502);
      const messages = (await r.json()).reverse().map((m) => ({ at: m.timestamp, by: m.author?.global_name || m.author?.username, text: m.content, files: (m.attachments || []).map((x) => x.url), embeds: (m.embeds || []).map((e) => [e.title, e.description].filter(Boolean).join(": ")) }));
      // Its text comes only with the Message Content intent (flags 1<<18 or 1<<19): said, so a blank read is understood.
      const app = await call("/applications/@me").then((r) => r.json()).catch(() => null);
      return json({ name: info?.name, app: app && { name: app.name, content: ((app.flags ?? 0) & (3 << 18)) !== 0 }, messages });
    }
    if (url.pathname === "/announce" && req.method === "POST") return allowed(req, env) ? json(await announce(env, { force: url.searchParams.get("force") === "1", only: url.searchParams.get("only") })) : json({ error: "no" }, 403);
    if (url.pathname === "/preview") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const rel = await latest();
      return json(rel ? messages(rel, env.STREAMLAH_DISCORD_BUGS) : { error: "no release yet" });
    }
    return new Response("StreamLah Assistant", { headers: { "content-type": "text/plain" } });
  },
};
