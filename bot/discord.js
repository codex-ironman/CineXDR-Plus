/**
 * StreamLah Assistant in Discord: /issues lists the posts in #bug-reports (a forum) that aren't tagged done.
 * Only those who can manage messages see the command; the answer is shown to the one who asked alone.
 *
 * It is the bot that pins the release posts (STREAMLAH_DISCORD_BOT_TOKEN); it needs to see #bug-reports and read
 * its history. POST /discord/register (Authorization: Bearer ADMIN_TOKEN), once after deploying, does the rest with
 * its token: keeps the app's public key (KV "discordKey"), points the app's Interactions URL at POST /discord, and
 * puts the command in Discord. Discord signs each command with that key.
 */
import { REPO } from "./telegram.js";

const API = "https://discord.com/api/v10";
/** A tag that closes a report: done, and the words people use for it. */
export const DONE = /\b(done|solved|fixed|resolved|closed)\b/i;

const hex = (h) => new Uint8Array(String(h).match(/../g).map((b) => parseInt(b, 16)));

/** Whether Discord sent this: its signature over the timestamp and the body. */
export async function signed(publicKey, signature, timestamp, body) {
  if (!publicKey || !signature || !timestamp) return false;
  try {
    const key = await crypto.subtle.importKey("raw", hex(publicKey), { name: "Ed25519" }, false, ["verify"]);
    return await crypto.subtle.verify("Ed25519", key, hex(signature), new TextEncoder().encode(timestamp + body));
  } catch { return false; }
}

const bot = (env, path, init = {}) => fetch(API + path, {
  ...init,
  headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}`, "content-type": "application/json", "user-agent": `DiscordBot (https://github.com/${REPO}, 1)`, ...(init.headers || {}) },
});
const got = async (r) => { if (!r.ok) throw new Error(`Discord ${r.status}: ${(await r.text()).slice(0, 200)}`); return r.json(); };

/** The forum's posts, open and archived (archived ones a page of 100 at a time, at most 1000), and its tags by id. */
export async function forum(env, guild, channel) {
  const ch = await got(await bot(env, `/channels/${channel}`));
  const tags = Object.fromEntries((ch.available_tags || []).map((t) => [t.id, t.name]));
  const active = (await got(await bot(env, `/guilds/${guild}/threads/active`))).threads.filter((t) => t.parent_id === channel);
  const archived = [];
  let before = "";
  for (let i = 0; i < 10; i++) {
    const page = await got(await bot(env, `/channels/${channel}/threads/archived/public?limit=100${before ? "&before=" + encodeURIComponent(before) : ""}`));
    archived.push(...page.threads);
    if (!page.has_more || !page.threads.length) break;
    before = page.threads[page.threads.length - 1].thread_metadata.archive_timestamp;
  }
  const seen = new Set();
  return { tags, threads: [...active, ...archived].filter((t) => !seen.has(t.id) && seen.add(t.id)) };
}

/** Posts not tagged done, newest first. */
export function open({ tags, threads }) {
  const born = (t) => Date.parse(t.thread_metadata?.create_timestamp || "") || Number(BigInt(t.id) >> 22n) + 1420070400000;
  return threads.filter((t) => !(t.applied_tags || []).some((id) => DONE.test(tags[id] || "")))
    .map((t) => ({ id: t.id, name: t.name, at: born(t), tags: (t.applied_tags || []).map((id) => tags[id]).filter(Boolean), replies: t.message_count ?? 0 }))
    .sort((a, b) => b.at - a.at);
}

const ago = (ms) => { const d = Math.floor(ms / 86_400_000); return d < 1 ? "today" : d === 1 ? "1 day" : `${d} days`; };

/** The answer: one line a post, as many as Discord's embed holds. */
export function card(list, channel, now = Date.now()) {
  if (!list.length) return { embeds: [{ title: "No open bug reports", description: `Everything in <#${channel}> is tagged done. 🎉`, color: 0x7ed957 }] };
  const lines = []; let size = 0;
  for (const p of list) {
    const line = `• <#${p.id}> · ${ago(now - p.at)}${p.tags.length ? " · " + p.tags.join(", ") : ""}${p.replies ? ` · ${p.replies} 💬` : ""}`;
    if (size + line.length + 40 > 4000) break;
    lines.push(line); size += line.length + 1;
  }
  const more = list.length - lines.length;
  return { embeds: [{ title: `${list.length} open in #bug-reports`, description: lines.join("\n") + (more ? `\n…and ${more} more` : ""), color: 0xc6f04e, footer: { text: "Not tagged done · newest first" } }] };
}

/** Puts /issues in Discord, for those who can manage messages, in servers only. */
export async function register(env, origin) {
  const app = await got(await bot(env, "/oauth2/applications/@me"));
  const at = `${origin}/discord`;
  // Commands already answered somewhere else stay so: that address isn't taken over.
  if (app.interactions_endpoint_url && app.interactions_endpoint_url !== at) return { ok: false, app: app.id, error: `The app already sends its commands to ${app.interactions_endpoint_url}; nothing changed` };
  // The key first: Discord checks the new address at once, with a signed ping.
  await env.STATE.put("discordKey", app.verify_key);
  const hook = app.interactions_endpoint_url === at ? null : await bot(env, "/applications/@me", { method: "PATCH", body: JSON.stringify({ interactions_endpoint_url: at }) });
  if (hook && !hook.ok) return { ok: false, app: app.id, error: `Interactions URL not set (${hook.status}): ${(await hook.text()).slice(0, 300)}` };
  // Added beside the app's other commands, not in their place.
  const r = await bot(env, `/applications/${app.id}/commands`, { method: "POST", body: JSON.stringify({ name: "issues", description: "Bug reports in #bug-reports not tagged done", default_member_permissions: "8192", contexts: [0] }) });
  return { ok: r.ok, app: app.id, endpoint: at, command: r.ok ? "/issues" : `${r.status}: ${(await r.text()).slice(0, 300)}` };
}

/** An interaction from Discord: its ping, or /issues (answered at once as "thinking", then filled in). */
export async function interaction(env, req, ctx) {
  const body = await req.text();
  if (!await signed(env.STREAMLAH_DISCORD_PUBLIC_KEY || await env.STATE.get("discordKey"), req.headers.get("x-signature-ed25519"), req.headers.get("x-signature-timestamp"), body)) return new Response("bad signature", { status: 401 });
  const i = JSON.parse(body);
  const reply = (o) => new Response(JSON.stringify(o), { headers: { "content-type": "application/json" } });
  if (i.type === 1) return reply({ type: 1 });
  if (i.type !== 2 || i.data?.name !== "issues") return reply({ type: 4, data: { content: "I don't know that one.", flags: 64 } });
  const channel = env.STREAMLAH_DISCORD_BUGS;
  const fill = async () => {
    let msg;
    try { msg = card(open(await forum(env, i.guild_id, channel)), channel); }
    catch (e) { msg = { content: `Couldn't read <#${channel}>: ${e.message}. The bot needs to see that channel and read its history.` }; }
    await fetch(`${API}/webhooks/${i.application_id}/${i.token}/messages/@original`, { method: "PATCH", headers: { "content-type": "application/json" }, body: JSON.stringify({ ...msg, allowed_mentions: { parse: [] } }) });
  };
  ctx.waitUntil(fill());
  // Only the one who asked sees it.
  return reply({ type: 5, data: { flags: 64 } });
}
