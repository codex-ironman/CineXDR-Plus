// What LNReader's plugins require ("@libs/fetch", cheerio, htmlparser2, dayjs and the rest), over nuvio.js's
// fetch, URL and Buffer. Bundled by build.sh into files/lnreader.js; run before a plugin, then __ln_call.
// The @libs are as LNReader's own (MIT, github.com/LNReader/lnreader-plugins, src/lib).

import * as cheerio from 'cheerio';
import * as htmlparser2 from 'htmlparser2';
import dayjs from 'dayjs';
import { gcm } from '@noble/ciphers/aes';

const G = globalThis;
function bridge(channel, payload) { return G.sendMessage(channel, JSON.stringify(payload === undefined ? {} : payload)); }

// ---------------------------------------------------------------- the host's fetch, with what it is asked for besides
// A request may want its body as base64 (a file) or read in a charset of its own (gbk): the host does both.
let extra = null;
const send = G.sendMessage;
G.sendMessage = function (channel, text) {
  if (channel === 'nuvio_fetch' && extra) {
    const o = JSON.parse(text);
    Object.assign(o, extra);
    extra = null;
    text = JSON.stringify(o);
  }
  return send(channel, text);
};

class FormData {
  constructor() { this._parts = []; }
  append(k, v) { this._parts.push([String(k), v == null ? '' : String(v)]); }
  set(k, v) { this.delete(k); this.append(k, v); }
  delete(k) { this._parts = this._parts.filter(p => p[0] !== String(k)); }
  get(k) { const p = this._parts.find(x => x[0] === String(k)); return p ? p[1] : null; }
  getAll(k) { return this._parts.filter(x => x[0] === String(k)).map(x => x[1]); }
  has(k) { return this._parts.some(x => x[0] === String(k)); }
  entries() { return this._parts.slice()[Symbol.iterator](); }
  forEach(fn) { this._parts.forEach(p => fn(p[1], p[0], this)); }
  [Symbol.iterator]() { return this.entries(); }
  toString() { return this._parts.map(p => encodeURIComponent(p[0]) + '=' + encodeURIComponent(p[1])).join('&'); }
}
G.FormData = FormData;

const plainFetch = G.fetch;
function hasHeader(h, name) {
  if (!h) return false;
  if (typeof h.has === 'function') return h.has(name);
  return Object.keys(h).some(k => k.toLowerCase() === name.toLowerCase());
}
// A form goes as the sites' PHP reads it either way: as fields in the address's way.
G.fetch = function (input, init) {
  init = init || {};
  if (init.body instanceof FormData) {
    const headers = init.headers && typeof init.headers.forEach === 'function' && !Array.isArray(init.headers) ? init.headers : Object.assign({}, init.headers || {});
    if (!hasHeader(headers, 'content-type')) {
      if (typeof headers.set === 'function') headers.set('Content-Type', 'application/x-www-form-urlencoded');
      else headers['Content-Type'] = 'application/x-www-form-urlencoded';
    }
    init = Object.assign({}, init, { body: init.body.toString(), headers });
  }
  return plainFetch(input, init);
};

const AGENT = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36';
function makeInit(init) {
  const defaults = { 'Accept': '*/*', 'Accept-Language': '*', 'Sec-Fetch-Mode': 'cors', 'User-Agent': AGENT };
  init = Object.assign({}, init || {});
  if (init.headers && typeof init.headers.forEach === 'function' && !Array.isArray(init.headers)) {
    const h = init.headers;
    Object.keys(defaults).forEach(k => { if (!h.get(k)) h.set(k, defaults[k]); });
  } else {
    const own = {};
    Object.keys(init.headers || {}).forEach(k => { if (init.headers[k] !== undefined && init.headers[k] !== null) own[k] = init.headers[k]; });
    const merged = {};
    Object.keys(defaults).forEach(k => { if (!Object.keys(own).some(o => o.toLowerCase() === k.toLowerCase())) merged[k] = defaults[k]; });
    init.headers = Object.assign(merged, own);
  }
  return init;
}
async function fetchApi(url, init) { return G.fetch(url, makeInit(init)); }
async function fetchFile(url, init) {
  try {
    extra = { as: 'base64' };
    const res = await G.fetch(url, makeInit(init));
    if (!res.ok) return '';
    return await res.text();
  } catch (e) { return ''; } finally { extra = null; }
}
async function fetchText(url, init, encoding) {
  try {
    const e = String(encoding || 'utf-8').toLowerCase();
    if (e !== 'utf-8' && e !== 'utf8') extra = { charset: e };
    const res = await G.fetch(url, makeInit(init));
    if (!res.ok) return '';
    return await res.text();
  } catch (e) { return ''; } finally { extra = null; }
}
async function fetchProto() { throw new Error('This source asks in a way CineXDR does not speak (protobuf)'); }
async function fetchViaWebview() { return { ok: false, html: '' }; }

// ---------------------------------------------------------------- storage, kept by the app between calls
const kept = G.__LN_STORE__ || {};
class Storage {
  constructor() {
    this.db = {};
    Object.keys(kept).forEach(k => { try { this.db[k] = JSON.parse(kept[k]); } catch (e) {} });
  }
  set(key, value, expires) {
    const item = { created: new Date().toISOString(), value, expires: expires instanceof Date ? expires.getTime() : expires };
    this.db[key] = item;
    try { bridge('sky_pref', { key: String(key), value: JSON.stringify(item) }); } catch (e) {}
  }
  get(key, raw) {
    const item = this.db[key];
    if (item && item.expires && Date.now() > item.expires) { this.delete(key); return undefined; }
    if (item === undefined) {
      // A setting not yet set: as the plugin says it starts.
      const s = G.__ln_settings && G.__ln_settings[key];
      return s ? s.value : undefined;
    }
    return raw ? item : item.value;
  }
  getAllKeys() { return Object.keys(this.db); }
  delete(key) { delete this.db[key]; try { bridge('sky_pref', { key: String(key), value: null }); } catch (e) {} }
  clearAll() { Object.keys(this.db).forEach(k => this.delete(k)); }
}
class LocalStorage { constructor() { this.db = {}; } get() { return this.db; } }
const storage = new Storage();

// ---------------------------------------------------------------- the rest of @libs
const NovelStatus = {
  Unknown: 'Unknown', Ongoing: 'Ongoing', Completed: 'Completed', Licensed: 'Licensed', PublishingFinished: 'Publishing Finished',
  Cancelled: 'Cancelled', OnHiatus: 'On Hiatus', STUB: 'STUB', Inactive: 'Inactive',
};
const FilterTypes = { TextInput: 'Text', Picker: 'Picker', CheckboxGroup: 'Checkbox', Switch: 'Switch', ExcludableCheckboxGroup: 'XCheckbox', MultiText: 'MultiText' };
const PluginError = {
  Captcha: 'Captcha error, please open in webview', Cloudflare: 'Cloudflare is blocking requests. Try again later.',
  RateLimited: 'Too many requests (429). Please try again later.', NotFound: 'Content not found (404), it may have been removed from this source.',
  NovelNotFound: 'Novel not found (404), it may have been removed from this source.', ChapterNotFound: 'Chapter not found (404), it may have been removed from this source.',
  AuthRequired: 'Authentication required. Please log in via WebView.', EmptyContent: 'No readable content was found.',
  InvalidResponse: 'Invalid response from source.', NetworkError: 'Could not reach site, please try to open in webview.',
};
const CODES = Object.keys(PluginError).map(k => PluginError[k]);
function createPluginError(code, options) {
  const error = new Error((options && options.message) || code);
  error.name = 'PluginError'; error.code = code;
  if (options && options.status !== undefined) error.status = options.status;
  if (options && options.url) error.url = options.url;
  return error;
}
const STATUS = { 403: PluginError.Cloudflare, 404: PluginError.NotFound, 429: PluginError.RateLimited, 503: PluginError.Cloudflare };
function httpError(status, message, url) {
  const code = STATUS[status] || PluginError.NetworkError;
  return createPluginError(code, { status, message: message || (code === PluginError.NetworkError && status ? 'Could not reach site (' + status + '), please try to open in webview.' : code), url });
}
function checkResponse(response, options) {
  if (response.ok || (options && options.search && response.status === 404)) return response;
  if (response.status === 404 && options && options.notFoundCode) throw createPluginError(options.notFoundCode, { status: 404, message: options.message, url: response.url || undefined });
  throw httpError(response.status, options && options.message, response.url || undefined);
}
const CHALLENGES = ['just a moment...', 'attention required! | cloudflare', 'access denied', 'ddos-guard', 'please wait...', 'checking your browser before accessing'];
function hostBase(u) { try { const p = new URL(u).hostname.split('.'); return p.slice(-2).join('.'); } catch (e) { return ''; } }
function appStore(u) { return !!u && /(play\.google\.com|apps\.apple\.com)/.test(u); }
function isChallengeHtml(html, requestUrl, responseUrl) {
  if (appStore(responseUrl)) return false;
  if (requestUrl && responseUrl) { const a = hostBase(requestUrl), b = hostBase(responseUrl); if (a && b && a !== b) return true; }
  const m = String(html || '').match(/<title[^>]*>([^<]*)<\/title>/i);
  const title = m ? m[1].trim().toLowerCase() : '';
  return !!title && (CHALLENGES.indexOf(title) !== -1 || /\bcloudflare\b/i.test(title));
}
function assertNoChallenge(html, requestUrl, responseUrl, message) {
  if (appStore(responseUrl)) throw createPluginError(PluginError.InvalidResponse, { message: message || 'Site redirected to an app store; content is unavailable on the web.', url: responseUrl });
  if (isChallengeHtml(html, requestUrl, responseUrl)) throw createPluginError(PluginError.Captcha, { status: 403, message, url: responseUrl || requestUrl });
}
function isPluginError(e) { return e instanceof Error && typeof e.code === 'string' && CODES.indexOf(e.code) !== -1; }
function isUrlAbsolute(url) {
  if (url) {
    if (url.indexOf('//') === 0) return true;
    if (url.indexOf('://') === -1) return false;
    if (url.indexOf('.') === -1) return false;
    if (url.indexOf('/') === -1) return false;
    if (url.indexOf(':') > url.indexOf('/')) return false;
    if (url.indexOf('://') < url.indexOf('.')) return true;
  }
  return false;
}

const modules = {
  'cheerio': Object.assign({ __esModule: true, default: cheerio }, cheerio),
  'htmlparser2': Object.assign({ __esModule: true }, htmlparser2),
  'dayjs': Object.assign(dayjs, { default: dayjs, __esModule: true }),
  '@libs/fetch': { fetchApi, fetchText, fetchFile, fetchProto, fetchViaWebview },
  '@libs/storage': { storage, localStorage: new LocalStorage(), sessionStorage: new LocalStorage() },
  '@libs/novelStatus': { NovelStatus },
  '@libs/filterInputs': { FilterTypes },
  '@libs/pluginError': { PluginError, createPluginError, httpError, checkResponse, isChallengeHtml, assertNoChallenge, isPluginError },
  '@libs/isAbsoluteUrl': { isUrlAbsolute },
  '@libs/aes': { gcm },
};
const nuvioRequire = G.require;
G.require = function (name) {
  const id = String(name || '');
  if (Object.prototype.hasOwnProperty.call(modules, id)) return modules[id];
  return nuvioRequire(id);
};
G.require.resolve = function (n) { return n; };

// ---------------------------------------------------------------- the calls the app makes
// Each filter at what it starts with, as LNReader hands them: {key: {type, value}}.
function startingFilters(filters) {
  const out = {};
  Object.keys(filters || {}).forEach(k => { const f = filters[k]; out[k] = { type: f.type, value: f.value }; });
  return out;
}
function plugin() {
  const m = G.__ln_module && G.__ln_module.exports;
  const p = m && (m.default || m);
  if (!p || typeof p.popularNovels !== 'function') throw new Error('It is not an LNReader plugin');
  return p;
}
function absolute(p, path, novel) {
  if (!path) return path;
  if (/^https?:\/\//.test(path)) return path;
  try { if (typeof p.resolveUrl === 'function') return p.resolveUrl(path, novel); } catch (e) {}
  try { return new URL(path, p.site).href; } catch (e) { return path; }
}
function items(list) {
  return (list || []).filter(x => x && x.path && x.name).map(x => ({ name: String(x.name), path: String(x.path), cover: x.cover ? String(x.cover) : null }));
}
function chapters(list) {
  return (list || []).filter(c => c && c.path).map(c => ({
    name: c.name == null ? null : String(c.name), path: String(c.path),
    releaseTime: c.releaseTime == null ? null : String(c.releaseTime),
    chapterNumber: typeof c.chapterNumber === 'number' && isFinite(c.chapterNumber) ? c.chapterNumber : null,
    page: c.page == null ? null : String(c.page),
    scanlator: Array.isArray(c.scanlator) ? c.scanlator.join(', ') : (c.scanlator == null ? null : String(c.scanlator)),
  }));
}
const calls = {
  async about() {
    const p = plugin();
    return { id: p.id, name: p.name, site: p.site, version: p.version, filters: p.filters || null, settings: p.pluginSettings || null, imageRequestInit: p.imageRequestInit || null };
  },
  async popular(page, latest, filters) {
    const p = plugin();
    const f = startingFilters(p.filters);
    Object.keys(filters || {}).forEach(k => { if (f[k]) f[k].value = filters[k]; });
    return items(await p.popularNovels(page, { showLatestNovels: !!latest, filters: f }));
  },
  async search(query, page) { return items(await plugin().searchNovels(query, page)); },
  // Its chapters whole: a plugin that gives them a page at a time is asked for every page.
  async novel(path) {
    const p = plugin();
    const n = await p.parseNovel(path);
    let all = chapters(n.chapters);
    const pages = Number(n.totalPages) || 0;
    if (pages > 1 && typeof p.parsePage === 'function') {
      const want = [];
      for (let i = all.length ? 2 : 1; i <= Math.min(pages, 400); i++) want.push(i);
      const got = {};
      let at = 0;
      async function worker() { while (at < want.length) { const i = want[at++]; try { got[i] = chapters((await p.parsePage(path, String(i))).chapters); } catch (e) { got[i] = []; } } }
      await Promise.all([worker(), worker(), worker(), worker()]);
      want.forEach(i => { all = all.concat(got[i] || []); });
    }
    return {
      name: n.name == null ? null : String(n.name), cover: n.cover || null, summary: n.summary == null ? null : String(n.summary),
      author: n.author || null, artist: n.artist || null, status: n.status || null,
      genres: n.genres == null ? null : String(n.genres), rating: typeof n.rating === 'number' ? n.rating : null,
      url: absolute(p, path, true), chapters: all,
    };
  },
  async chapter(path) { return String((await plugin().parseChapter(path)) || ''); },
};
G.__ln_call = function (name, args) {
  let done = false;
  const answer = v => { if (done) return; done = true; bridge('sky_result', { value: v === undefined ? null : v }); };
  const fail = e => { if (done) return; done = true; bridge('sky_result', { error: String((e && (e.message || e)) || 'It failed') }); };
  try {
    const fn = calls[name];
    if (!fn) { fail('No such call: ' + name); return; }
    fn.apply(null, args || []).then(answer, fail);
  } catch (e) { fail(e); }
};
