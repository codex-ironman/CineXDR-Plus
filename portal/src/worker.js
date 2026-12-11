// CineXDR+ Portal — Cloudflare Worker + D1.
// Admin panel at "/", admin API under /admin/api/*, app API under /api/app/*.
import { ADMIN_HTML } from "./admin.js";

const DAY = 86_400_000;
const enc = new TextEncoder();
const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
const randomHex = (n = 32) => hex(crypto.getRandomValues(new Uint8Array(n)));
const sha256 = async (s) => hex(await crypto.subtle.digest("SHA-256", enc.encode(s)));

async function hashPassword(password, salt) {
  const key = await crypto.subtle.importKey("raw", enc.encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: enc.encode(salt), iterations: 100_000 }, key, 256);
  return hex(bits);
}
// Same time whatever the strings, so a wrong password takes as long as a nearly right one.
function same(a, b) {
  const x = enc.encode(String(a)), y = enc.encode(String(b));
  let d = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) d |= (x[i] || 0) ^ (y[i] || 0);
  return d === 0;
}

const json = (data, status = 200, headers = {}) =>
  new Response(JSON.stringify(data), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", ...headers } });
const fail = (error, status = 400) => json({ ok: false, error }, status);
const cleanId = (s) => String(s || "").trim().toLowerCase();
const validId = (s) => /^[a-z0-9._-]{3,32}$/.test(s);

async function body(req) { try { return await req.json(); } catch { return {}; } }

async function getSettings(env) {
  const rows = (await env.DB.prepare("SELECT key, value FROM settings").all()).results;
  const s = { locked: true, notice: "", keys: {}, discoverPassword: "Harshit300" };
  for (const r of rows) { try { s[r.key] = JSON.parse(r.value); } catch { /* ignore */ } }
  return s;
}

// What the app is given: the user, CloudStream repos, Stremio add-ons and settings.
async function appConfig(env, user) {
  const repos = (await env.DB.prepare("SELECT url, name, install_all, plugins FROM repos WHERE enabled = 1 ORDER BY sort, id").all()).results;
  const addons = (await env.DB.prepare("SELECT url, name, enabled FROM addons ORDER BY sort, id").all()).results;
  const s = await getSettings(env);
  const keys = Object.fromEntries(Object.entries(s.keys || {}).filter(([, v]) => v));
  return {
    ok: true,
    user: { id: user.id, name: user.name, expires: user.expires_at },
    repos: repos.map((r) => ({ url: r.url, name: r.name, installAll: !!r.install_all, plugins: (r.plugins || "").split(",").map((x) => x.trim()).filter(Boolean) })),
    addons: addons.map((a) => ({ url: a.url, name: a.name, off: !a.enabled })),
    settings: { locked: !!s.locked, notice: s.notice || "", keys, discoverPassword: s.discoverPassword || "" },
  };
}

function userProblem(u, now) {
  if (!u) return "This ID doesn't exist";
  if (u.blocked) return "This ID is blocked. Contact the admin";
  if (u.expires_at && u.expires_at < now) return "This ID has expired. Contact the admin to extend it";
  return null;
}

async function appLogin(req, env) {
  const b = await body(req);
  const id = cleanId(b.user), now = Date.now();
  const device = String(b.device || "").slice(0, 64);
  if (!id || !b.password || !device) return fail("Enter your ID and password");
  const u = await env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(id).first();
  if (!u || !same(await hashPassword(String(b.password), u.salt), u.pass_hash)) return fail("Wrong ID or password", 401);
  const why = userProblem(u, now);
  if (why) return fail(why, 403);
  // One token per device: signing in again on the same device replaces its old one.
  await env.DB.prepare("DELETE FROM devices WHERE user_id = ? AND device = ?").bind(id, device).run();
  const count = (await env.DB.prepare("SELECT COUNT(*) AS n FROM devices WHERE user_id = ?").bind(id).first()).n;
  if (u.max_devices > 0 && count >= u.max_devices) return fail(`Device limit reached (${u.max_devices}). Ask the admin to reset devices`, 403);
  const token = randomHex();
  await env.DB.batch([
    env.DB.prepare("INSERT INTO devices (token_hash, user_id, device, name, version, created_at, last_seen) VALUES (?, ?, ?, ?, ?, ?, ?)")
      .bind(await sha256(token), id, device, String(b.name || "").slice(0, 60), String(b.version || "").slice(0, 30), now, now),
    env.DB.prepare("UPDATE users SET last_seen = ? WHERE id = ?").bind(now, id),
  ]);
  return json({ ok: true, token, config: await appConfig(env, u) });
}

async function appUser(req, env) {
  const token = (req.headers.get("authorization") || "").replace(/^Bearer\s+/i, "");
  if (!token) return { error: fail("Signed out", 401) };
  const d = await env.DB.prepare("SELECT * FROM devices WHERE token_hash = ?").bind(await sha256(token)).first();
  if (!d) return { error: fail("You were signed out. Sign in again", 401) };
  const u = await env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(d.user_id).first();
  const why = userProblem(u, Date.now());
  if (why) return { error: fail(why, 403) };
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare("UPDATE devices SET last_seen = ? WHERE token_hash = ?").bind(now, d.token_hash),
    env.DB.prepare("UPDATE users SET last_seen = ? WHERE id = ?").bind(now, u.id),
  ]);
  return { user: u };
}

// ---------- Admin ----------
const COOKIE = "cx_admin";
async function adminOk(req, env) {
  const m = (req.headers.get("cookie") || "").match(new RegExp(`${COOKIE}=([a-f0-9]+)`));
  if (!m) return false;
  const row = await env.DB.prepare("SELECT expires_at FROM admin_sessions WHERE token_hash = ?").bind(await sha256(m[1])).first();
  return !!row && row.expires_at > Date.now();
}

async function adminLogin(req, env) {
  const b = await body(req);
  if (!env.ADMIN_ID || !env.ADMIN_PASSWORD) return fail("Set ADMIN_ID and ADMIN_PASSWORD secrets first", 500);
  if (!same(String(b.id || ""), env.ADMIN_ID) || !same(String(b.password || ""), env.ADMIN_PASSWORD)) return fail("Wrong admin ID or password", 401);
  const token = randomHex(), now = Date.now();
  await env.DB.batch([
    env.DB.prepare("DELETE FROM admin_sessions WHERE expires_at < ?").bind(now),
    env.DB.prepare("INSERT INTO admin_sessions (token_hash, expires_at) VALUES (?, ?)").bind(await sha256(token), now + 7 * DAY),
  ]);
  return json({ ok: true }, 200, { "set-cookie": `${COOKIE}=${token}; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=${7 * 86400}` });
}

async function fetchJson(url) {
  const r = await fetch(url, { headers: { "user-agent": "CineXDR-Portal" }, redirect: "follow", cf: { cacheTtl: 0 } });
  if (!r.ok) throw new Error(`HTTP ${r.status}`);
  const data = await r.json();
  // A short code is kept as where it leads, but not a GitHub download signed for minutes only.
  return { data, url: /release-assets\.githubusercontent|objects\.githubusercontent/.test(r.url) ? url : r.url };
}
// What CloudStream accepts for a repo: an address, a cloudstreamrepo:// link, or a short code (cutt.ly; "!code" for py.md).
function repoCandidates(input) {
  const t = input.trim();
  const link = t.match(/^(cloudstreamrepo:\/\/|https?:\/\/cs\.repo\/\??)/i);
  if (link) { const rest = t.slice(link[0].length); return [/^https?:\/\//i.test(rest) ? rest : "https://" + rest]; }
  if (/^!?[A-Za-z0-9_-]+$/.test(t)) {
    const short = (c) => (c.startsWith("!") ? `https://py.md/${c.slice(1)}` : `https://cutt.ly/${c}`);
    return [...new Set([short(t), short(t.toLowerCase())])];
  }
  return [/^https?:\/\//i.test(t) ? t : "https://" + t];
}
const addonBase = (u) => u.trim().replace(/^stremio:\/\//i, "https://").replace(/\/manifest\.json$/i, "").replace(/\/+$/, "");

async function state(env) {
  const now = Date.now();
  const users = (await env.DB.prepare("SELECT id, name, note, expires_at, blocked, max_devices, created_at, last_seen FROM users ORDER BY created_at DESC").all()).results;
  const devices = (await env.DB.prepare("SELECT user_id, device, name, version, last_seen FROM devices ORDER BY last_seen DESC").all()).results;
  const byUser = {};
  for (const d of devices) (byUser[d.user_id] ||= []).push(d);
  return {
    ok: true, now,
    users: users.map((u) => ({ ...u, devices: byUser[u.id] || [] })),
    repos: (await env.DB.prepare("SELECT * FROM repos ORDER BY sort, id").all()).results,
    addons: (await env.DB.prepare("SELECT * FROM addons ORDER BY sort, id").all()).results,
    settings: await getSettings(env),
  };
}

async function admin(req, env, path) {
  const m = req.method;
  const b = m === "GET" || m === "DELETE" ? {} : await body(req);
  const now = Date.now();
  let r;
  if (path === "/state" && m === "GET") return json(await state(env));

  // Users
  if (path === "/users" && m === "POST") {
    const id = cleanId(b.id);
    if (!validId(id)) return fail("ID: 3-32 letters, numbers, . _ -");
    if (!b.password || String(b.password).length < 4) return fail("Password: at least 4 characters");
    if (await env.DB.prepare("SELECT 1 FROM users WHERE id = ?").bind(id).first()) return fail("That ID already exists");
    const days = Number(b.days) || 0, salt = randomHex(16);
    await env.DB.prepare("INSERT INTO users (id, pass_hash, salt, name, note, expires_at, blocked, max_devices, created_at) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)")
      .bind(id, await hashPassword(String(b.password), salt), salt, String(b.name || ""), String(b.note || ""), days > 0 ? now + days * DAY : 0, Math.max(0, Number(b.max_devices ?? 1) | 0), now).run();
    return json({ ok: true });
  }
  if ((r = path.match(/^\/users\/([^/]+)(\/[a-z-]+)?$/))) {
    const id = decodeURIComponent(r[1]), act = r[2] || "";
    const u = await env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(id).first();
    if (!u) return fail("No such user", 404);
    if (act === "" && m === "DELETE") { await env.DB.batch([env.DB.prepare("DELETE FROM devices WHERE user_id = ?").bind(id), env.DB.prepare("DELETE FROM users WHERE id = ?").bind(id)]); return json({ ok: true }); }
    if (act === "/block" && m === "POST") { await env.DB.prepare("UPDATE users SET blocked = ? WHERE id = ?").bind(b.blocked ? 1 : 0, id).run(); return json({ ok: true }); }
    if (act === "/extend" && m === "POST") {
      const days = Number(b.days) || 0;
      let exp;
      if (b.never) exp = 0;
      else if (b.date) exp = Date.parse(b.date + "T23:59:59+05:30");
      else exp = Math.max(now, u.expires_at || now) + days * DAY;
      if (!Number.isFinite(exp)) return fail("Bad date");
      await env.DB.prepare("UPDATE users SET expires_at = ? WHERE id = ?").bind(exp, id).run();
      return json({ ok: true, expires_at: exp });
    }
    if (act === "/password" && m === "POST") {
      if (!b.password || String(b.password).length < 4) return fail("Password: at least 4 characters");
      const salt = randomHex(16);
      await env.DB.batch([
        env.DB.prepare("UPDATE users SET pass_hash = ?, salt = ? WHERE id = ?").bind(await hashPassword(String(b.password), salt), salt, id),
        env.DB.prepare("DELETE FROM devices WHERE user_id = ?").bind(id),
      ]);
      return json({ ok: true });
    }
    if (act === "/edit" && m === "POST") {
      await env.DB.prepare("UPDATE users SET name = ?, note = ?, max_devices = ? WHERE id = ?").bind(String(b.name ?? u.name), String(b.note ?? u.note), Math.max(0, Number(b.max_devices ?? u.max_devices) | 0), id).run();
      return json({ ok: true });
    }
    if (act === "/reset-devices" && m === "POST") { await env.DB.prepare("DELETE FROM devices WHERE user_id = ?").bind(id).run(); return json({ ok: true }); }
  }

  // CloudStream repos and Stremio add-ons
  for (const table of ["repos", "addons"]) {
    if (path === `/${table}` && m === "POST") {
      let url = String(b.url || "").trim();
      if (!url) return fail(table === "repos" ? "Enter a repo address or short code" : "Enter the add-on address");
      let name = String(b.name || ""), logo = "";
      if (table === "addons") {
        if (!/^(https?|stremio):\/\//i.test(url)) return fail("Address must start with https:// or stremio://");
        url = addonBase(url) + "/manifest.json";
        try {
          const man = (await fetchJson(url)).data;
          if (!man.id || !Array.isArray(man.resources)) return fail("That address is not a Stremio add-on");
          name ||= man.name || ""; logo = man.logo || "";
        } catch (e) { if (!b.force) return fail(`Couldn't read it (${e.message}). Tick "add anyway" to add it without checking`); }
      } else {
        let found = null, why = "";
        for (const c of repoCandidates(url)) {
          try {
            const got = await fetchJson(c);
            if (!Array.isArray(got.data.pluginLists) && !Array.isArray(got.data.repos)) { why = "not a CloudStream repo (no pluginLists)"; continue; }
            found = got; break;
          } catch (e) { why = e.message; }
        }
        if (found) { url = found.url; name ||= found.data.name || ""; }
        else if (!b.force) return fail(`Couldn't read it (${why}). Check the code or address, or tick "add anyway"`);
        else url = repoCandidates(url)[0];
      }
      if (await env.DB.prepare(`SELECT 1 FROM ${table} WHERE url = ?`).bind(url).first()) return fail("Already added");
      const sort = ((await env.DB.prepare(`SELECT MAX(sort) AS s FROM ${table}`).first()).s || 0) + 1;
      if (table === "repos") await env.DB.prepare("INSERT INTO repos (url, name, install_all, plugins, enabled, sort, created_at) VALUES (?, ?, ?, ?, 1, ?, ?)").bind(url, name, b.install_all ? 1 : 0, String(b.plugins || ""), sort, now).run();
      else await env.DB.prepare("INSERT INTO addons (url, name, logo, enabled, sort, created_at) VALUES (?, ?, ?, 1, ?, ?)").bind(url, name, logo, sort, now).run();
      return json({ ok: true });
    }
    if ((r = path.match(new RegExp(`^/${table}/(\\d+)(/move)?$`)))) {
      const id = Number(r[1]);
      if (m === "DELETE") { await env.DB.prepare(`DELETE FROM ${table} WHERE id = ?`).bind(id).run(); return json({ ok: true }); }
      if (r[2] && m === "POST") {
        const rows = (await env.DB.prepare(`SELECT id FROM ${table} ORDER BY sort, id`).all()).results.map((x) => x.id);
        const i = rows.indexOf(id), j = i + (b.up ? -1 : 1);
        if (i < 0 || j < 0 || j >= rows.length) return json({ ok: true });
        [rows[i], rows[j]] = [rows[j], rows[i]];
        await env.DB.batch(rows.map((rid, k) => env.DB.prepare(`UPDATE ${table} SET sort = ? WHERE id = ?`).bind(k + 1, rid)));
        return json({ ok: true });
      }
      if (m === "POST") {
        if (table === "repos") await env.DB.prepare("UPDATE repos SET name = COALESCE(?, name), install_all = COALESCE(?, install_all), plugins = COALESCE(?, plugins), enabled = COALESCE(?, enabled) WHERE id = ?")
          .bind(b.name ?? null, b.install_all == null ? null : b.install_all ? 1 : 0, b.plugins ?? null, b.enabled == null ? null : b.enabled ? 1 : 0, id).run();
        else await env.DB.prepare("UPDATE addons SET name = COALESCE(?, name), enabled = COALESCE(?, enabled) WHERE id = ?")
          .bind(b.name ?? null, b.enabled == null ? null : b.enabled ? 1 : 0, id).run();
        return json({ ok: true });
      }
    }
  }

  // A repo's extensions, for choosing which ones the apps install
  if ((r = path.match(/^\/repos\/(\d+)\/plugins$/)) && m === "GET") {
    const row = await env.DB.prepare("SELECT url FROM repos WHERE id = ?").bind(Number(r[1])).first();
    if (!row) return fail("No such repo", 404);
    try {
      const repo = (await fetchJson(row.url)).data;
      let lists = Array.isArray(repo.pluginLists) ? repo.pluginLists : [];
      if (!lists.length && Array.isArray(repo.repos)) for (const u of repo.repos) { try { lists.push(...((await fetchJson(u)).data.pluginLists || [])); } catch {} }
      const all = [];
      for (const u of lists) { try { const l = (await fetchJson(u)).data; if (Array.isArray(l)) all.push(...l); } catch {} }
      const seen = new Set();
      const plugins = all.map((x) => ({ id: x.internalName || x.packageName || x.name, name: x.name || x.internalName, lang: x.language || "", types: (x.tvTypes || []).join(", "), status: x.status ?? 1 }))
        .filter((x) => x.id && !seen.has(x.id) && seen.add(x.id)).sort((a, b) => String(a.name).localeCompare(String(b.name)));
      return json({ ok: true, plugins });
    } catch (e) { return fail(`Couldn't read the repo (${e.message})`, 502); }
  }

  // Settings
  if (path === "/settings" && m === "POST") {
    const keys = {};
    for (const k of ["realDebrid", "allDebrid", "torbox", "tmdb", "openSubtitles", "subdl"]) keys[k] = String(b.keys?.[k] || "").trim();
    const put = (k, v) => env.DB.prepare("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value").bind(k, JSON.stringify(v));
    await env.DB.batch([put("locked", !!b.locked), put("notice", String(b.notice || "")), put("keys", keys), put("discoverPassword", String(b.discoverPassword ?? "Harshit300"))]);
    return json({ ok: true });
  }
  return fail("Not found", 404);
}

// ---------- App updates: the private repo's releases, passed on by the portal ----------
const GH_REPO = "codex-ironman/CineXDR-Plus";
async function gh(env, path, accept = "application/vnd.github+json") {
  if (!env.GH_TOKEN) throw new Error("GH_TOKEN not set");
  return fetch(`https://api.github.com/repos/${GH_REPO}${path}`, { headers: { authorization: `Bearer ${env.GH_TOKEN}`, accept, "user-agent": "CineXDR-Portal" }, redirect: "follow" });
}
async function releases(req, env) {
  const r = await gh(env, "/releases?per_page=15");
  if (!r.ok) return fail(`GitHub answered ${r.status}`, 502);
  const base = new URL(req.url).origin;
  const list = (await r.json()).filter((x) => !x.draft).map((x) => ({
    tag_name: x.tag_name, body: x.body || "", draft: false, html_url: base + "/",
    assets: (x.assets || []).map((a) => ({ name: a.name, size: a.size, browser_download_url: `${base}/api/app/download/${a.id}` })),
  }));
  return json(list);
}
async function download(env, id) {
  const r = await gh(env, `/releases/assets/${id}`, "application/octet-stream");
  if (!r.ok) return fail(`GitHub answered ${r.status}`, 502);
  return new Response(r.body, { headers: { "content-type": "application/vnd.android.package-archive", "content-length": r.headers.get("content-length") || "", "content-disposition": "attachment; filename=CineXDR.apk" } });
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const p = url.pathname;
    try {
      if (p === "/api/app/login" && req.method === "POST") return await appLogin(req, env);
      if (p === "/api/app/config" && req.method === "GET") {
        const a = await appUser(req, env);
        return a.error || json(await appConfig(env, a.user));
      }
      if (p === "/api/app/releases" && req.method === "GET") return await releases(req, env);
      let d;
      if ((d = p.match(/^\/api\/app\/download\/(\d+)$/)) && req.method === "GET") return await download(env, d[1]);
      if (p === "/admin/login" && req.method === "POST") return await adminLogin(req, env);
      if (p === "/admin/logout" && req.method === "POST") return json({ ok: true }, 200, { "set-cookie": `${COOKIE}=; Path=/; Max-Age=0` });
      if (p.startsWith("/admin/api/")) {
        if (!(await adminOk(req, env))) return fail("Sign in again", 401);
        return await admin(req, env, p.slice("/admin/api".length));
      }
      if (p === "/" || p === "/admin") return new Response(ADMIN_HTML, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" } });
      return fail("Not found", 404);
    } catch (e) {
      return fail(`Server error: ${e.message}`, 500);
    }
  },
};
