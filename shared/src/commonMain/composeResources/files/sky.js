// What SkyStream's plugins are written against (SkyStream, GPL-3.0), on top of nuvio.js, which runs first:
// its fetch, crypto, cheerio's pages, URL, Buffer and the rest are theirs too.

(function () {
  var G = globalThis;
  var bridge = G.__nuvio_bridge;
  var prefs = __SKY_PREFS__;
  G.manifest = __SKY_MANIFEST__;

  // ------------------------------------------------------------ preferences
  // SkyStream answers these at once or as a promise; awaited or not, the value is the same here.
  G.getPreference = function (key) { var v = prefs[String(key)]; return v === undefined ? null : v; };
  G.setPreference = function (key, value) {
    var v = value === null || value === undefined ? null : (typeof value === 'object' ? JSON.stringify(value) : String(value));
    if (v === null) delete prefs[String(key)]; else prefs[String(key)] = v;
    bridge('sky_pref', { key: String(key), value: v });
  };

  // ------------------------------------------------------------------- http
  function words(h) {
    var out = {};
    if (!h || typeof h !== 'object') return out;
    Object.keys(h).forEach(function (k) { var v = h[k]; if (v !== null && v !== undefined && typeof v !== 'object' && typeof v !== 'function') out[k] = String(v); });
    return out;
  }
  function has(h, name) { return Object.keys(h).some(function (k) { return k.toLowerCase() === name; }); }
  function typeOf(h) { var t = ''; Object.keys(h).forEach(function (k) { if (k.toLowerCase() === 'content-type') t = h[k]; }); return t.toLowerCase(); }
  function form(o) { return Object.keys(o).map(function (k) { return encodeURIComponent(k) + '=' + encodeURIComponent(o[k] == null ? '' : String(o[k])); }).join('&'); }
  function request(method, url, headers, body) {
    if (method === 'POST' && headers && typeof headers === 'object' && !body && (headers.body || headers.headers)) { body = headers.body; headers = headers.headers; }
    var h = words(headers);
    if ((method === 'POST' || method === 'PUT' || method === 'PATCH') && !has(h, 'content-type')) h['Content-Type'] = 'application/x-www-form-urlencoded';
    if (body !== null && body !== undefined && typeof body === 'object' && !(body instanceof Uint8Array) && !(body instanceof ArrayBuffer)) {
      body = typeOf(h).indexOf('json') >= 0 ? JSON.stringify(body) : form(body);
    }
    return G.fetch(String(url), { method: method, headers: h, body: body === undefined ? null : body }).then(function (r) {
      return r.text().then(function (text) {
        var got = {};
        r.headers.forEach(function (v, k) { got[k] = v; });
        var out = { code: r.status, statusCode: r.status, status: r.status, body: text, headers: got, finalUrl: r.url || String(url) };
        if (r._networkError) out.error = r._networkError;
        return out;
      });
    });
  }
  function method(m) {
    return function (url, headers, body, cb) {
      if (m === 'GET' && typeof body === 'function') { cb = body; body = null; }
      return request(m, url, headers, body).then(function (res) { if (typeof cb === 'function') cb(res); return res; });
    };
  }
  G.http_get = method('GET');
  G.http_post = method('POST');
  G.http_put = method('PUT');
  G.http_delete = method('DELETE');
  G.http_parallel = function (requests) {
    return Promise.all((requests || []).map(function (r) { r = r || {}; return request(String(r.method || 'GET').toUpperCase(), r.url, r.headers, r.body); }));
  };
  G._fetch = function (url) { return G.http_get(url, {}); };

  // ------------------------------------------------------------------ pages
  function dom(op, payload) { return bridge('nuvio_dom_' + op, payload); }
  function asked(op, payload) { var t = dom(op, payload); try { return JSON.parse(t); } catch (e) { return []; } }
  function JSNode(doc, id) {
    this._doc = doc; this._id = id; this.nodeId = doc + ':' + id; this._d = null;
  }
  JSNode.prototype._described = function () {
    if (this._d === null) { var d = asked('describe', { doc: this._doc, nodes: [this._id] }); this._d = d.length ? d[0] : { tag: '', text: '', attrs: {} }; }
    return this._d;
  };
  function prop(name, get) { Object.defineProperty(JSNode.prototype, name, { get: get, configurable: true }); }
  prop('textContent', function () { return this._id ? this._described().text || '' : dom('text', { doc: this._doc, nodes: [] }); });
  prop('innerText', function () { return this.textContent; });
  prop('innerHTML', function () { return dom('html', { doc: this._doc, node: this._id }); });
  prop('outerHTML', function () { return dom('outer', { doc: this._doc, node: this._id }); });
  prop('tagName', function () { return this._id ? this._described().tag || '' : ''; });
  prop('nodeName', function () { return this.tagName.toUpperCase(); });
  prop('localName', function () { return this.tagName; });
  prop('attributes', function () { return this._id ? this._described().attrs || {} : {}; });
  prop('className', function () { return this.getAttribute('class') || ''; });
  prop('id', function () { return this.getAttribute('id') || ''; });
  prop('href', function () { return this.getAttribute('href'); });
  prop('src', function () { return this.getAttribute('src'); });
  prop('value', function () { return this.getAttribute('value'); });
  prop('classList', function () {
    var names = this.className.split(/\s+/).filter(Boolean);
    return { contains: function (c) { return names.indexOf(c) >= 0; }, length: names.length, item: function (i) { return names[i]; }, forEach: function (f) { names.forEach(f); }, toString: function () { return names.join(' '); } };
  });
  prop('dataset', function () {
    var a = this.attributes, out = {};
    Object.keys(a).forEach(function (k) { if (k.indexOf('data-') === 0) out[k.substring(5).replace(/-([a-z])/g, function (m, c) { return c.toUpperCase(); })] = a[k]; });
    return out;
  });
  function related(node, kind, selector) {
    if (!node._id) return [];
    return asked('relation', { doc: node._doc, nodes: [node._id], kind: kind, selector: selector || null }).map(function (id) { return new JSNode(node._doc, id); });
  }
  prop('children', function () { return related(this, 'children'); });
  prop('parentNode', function () { return related(this, 'parent')[0] || null; });
  prop('parentElement', function () { return this.parentNode; });
  prop('nextElementSibling', function () { return related(this, 'next')[0] || null; });
  prop('previousElementSibling', function () { return related(this, 'prev')[0] || null; });
  prop('firstElementChild', function () { return this.children[0] || null; });
  prop('lastElementChild', function () { var c = this.children; return c[c.length - 1] || null; });
  JSNode.prototype.getAttribute = function (name) { var v = this.attributes[String(name)]; return v === undefined ? null : v; };
  JSNode.prototype.hasAttribute = function (name) { return this.attributes[String(name)] !== undefined; };
  JSNode.prototype.querySelectorAll = function (q) {
    var doc = this._doc;
    return asked('query', { doc: doc, context: this._id || null, selector: String(q) }).map(function (id) { return new JSNode(doc, id); });
  };
  JSNode.prototype.querySelector = function (q) { return this.querySelectorAll(q)[0] || null; };
  JSNode.prototype.getElementsByTagName = function (t) { return this.querySelectorAll(String(t)); };
  JSNode.prototype.getElementsByClassName = function (c) { return this.querySelectorAll(String(c).trim().split(/\s+/).map(function (x) { return '.' + x; }).join('')); };
  JSNode.prototype.getElementById = function (i) { return this.querySelector('[id="' + String(i).replace(/"/g, '\\"') + '"]'); };
  JSNode.prototype.closest = function (q) { return related(this, 'closest', String(q))[0] || null; };
  JSNode.prototype.matches = function (q) { return this._id ? asked('filter', { doc: this._doc, nodes: [this._id], selector: String(q) }).length > 0 : false; };
  JSNode.prototype.toString = function () { return this.outerHTML; };

  function JSDocument(doc) { JSNode.call(this, doc, ''); }
  JSDocument.prototype = Object.create(JSNode.prototype);
  JSDocument.prototype.constructor = JSDocument;
  Object.defineProperty(JSDocument.prototype, 'body', { get: function () { return this.querySelector('body'); } });
  Object.defineProperty(JSDocument.prototype, 'head', { get: function () { return this.querySelector('head'); } });
  Object.defineProperty(JSDocument.prototype, 'documentElement', { get: function () { return this.querySelector('html'); } });
  Object.defineProperty(JSDocument.prototype, 'title', { get: function () { var t = this.querySelector('title'); return t ? t.textContent : ''; } });
  Object.defineProperty(JSDocument.prototype, 'outerHTML', { get: function () { return dom('html', { doc: this._doc, node: '' }); } });

  function load(html) { return new JSDocument(dom('load', { html: String(html == null ? '' : html) })); }
  G.JSDOM = function JSDOM(html) {
    var self = this;
    this.window = { document: load(html) };
    this._initPromise = Promise.resolve(this);
    this.waitForInit = function () { return self._initPromise; };
  };
  G.parseHtml = function (html) { return Promise.resolve(load(html)); };
  G.DOMParser = function () {};
  G.DOMParser.prototype.parseFromString = function (html) { return load(html); };
  function pick(node, attr) {
    switch (attr) {
      case undefined: case null: case 'textContent': return node.textContent;
      case 'innerHTML': return node.innerHTML;
      case 'outerHTML': return node.outerHTML;
      case 'tagName': return node.tagName;
      case 'className': return node.className;
      default: return node.getAttribute(attr);
    }
  }
  G.parse_html = function (html, selector, attr) {
    var doc = load(html);
    return Promise.resolve(doc.querySelectorAll(selector || '*').map(function (n) {
      return { text: n.textContent, html: n.innerHTML, attr: attr ? (pick(n, attr) || '') : '' };
    }));
  };
  function extract(root, map) {
    var out = {};
    Object.keys(map || {}).forEach(function (k) {
      var spec = map[k] || {};
      var all = root.querySelectorAll(spec.query || '*');
      out[k] = spec.first ? (all.length ? pick(all[0], spec.attr || 'textContent') : null) : all.map(function (n) { return pick(n, spec.attr || 'textContent'); });
    });
    return out;
  }
  G.nativeExtract = function (html, map) { return Promise.resolve(extract(load(html), map)); };
  G.nativeDomBatch = function (nodeId, queries) {
    var s = String(nodeId || ''), cut = s.indexOf(':');
    var root = cut < 0 ? new JSDocument(s) : new JSNode(s.substring(0, cut), s.substring(cut + 1));
    return (queries || []).map(function (q) {
      var all = root.querySelectorAll(q.query || '*');
      return q.first ? (all.length ? pick(all[0], q.attr || 'textContent') : null) : all.map(function (n) { return pick(n, q.attr || 'textContent'); });
    });
  };

  // --------------------------------------------------------------- helpers
  G.nativeRegex = function (text, pattern, group, caseSensitive) {
    try {
      var re = new RegExp(String(pattern), caseSensitive === false ? 'gi' : 'g'), out = [], m;
      while ((m = re.exec(String(text || ''))) !== null) { if (m[group || 0] !== undefined) out.push(m[group || 0]); if (m[0] === '') re.lastIndex++; }
      return out;
    } catch (e) { return []; }
  };
  function path(o, p) {
    var parts = String(p).split('.');
    for (var i = 0; i < parts.length; i++) {
      if (o == null) return null;
      var part = parts[i];
      if (/\[\*\]$/.test(part)) {
        var key = part.slice(0, -3);
        if (key) o = o[key];
        if (!Array.isArray(o)) return null;
        var rest = parts.slice(i + 1).join('.');
        return rest ? o.map(function (x) { return path(x, rest); }) : o;
      }
      var at = /^(.+)\[(\d+)\]$/.exec(part);
      if (at) { o = o[at[1]]; if (!Array.isArray(o) || Number(at[2]) >= o.length) return null; o = o[Number(at[2])]; continue; }
      o = typeof o === 'object' ? o[part] : null;
    }
    return o === undefined ? null : o;
  }
  G.nativeJsonExtract = function (json, paths) {
    try { var o = JSON.parse(json), out = {}; (paths || []).forEach(function (p) { out[p] = path(o, p); }); return out; } catch (e) { return {}; }
  };
  function hexOf(text) { var b = new TextEncoder().encode(String(text)), h = ''; for (var i = 0; i < b.length; i++) h += (b[i] < 16 ? '0' : '') + b[i].toString(16); return h; }
  function hexOfBytes(b) { var h = ''; for (var i = 0; i < b.length; i++) h += (b[i] < 16 ? '0' : '') + b[i].toString(16); return h; }
  function bytesOfHex(h) { var out = new Uint8Array(h.length / 2); for (var i = 0; i < out.length; i++) out[i] = parseInt(h.substr(i * 2, 2), 16); return out; }
  function crypt(payload) {
    var raw = bridge('nuvio_crypto', payload);
    if (raw && raw.indexOf('__NUVIO_ERR__') === 0) throw new Error(raw.substring(13));
    return raw;
  }
  G.nativeMd5 = function (input) { return crypt({ op: 'digest', alg: 'MD5', data: hexOf(input) }); };
  G.nativeSha256 = function (input) { return crypt({ op: 'digest', alg: 'SHA256', data: hexOf(input) }); };
  function b64bytes(s) { return new Uint8Array(G.Buffer.from(String(s).replace(/\s+/g, ''), 'base64')); }
  G.crypto = G.crypto || {};
  G.crypto.decryptAES = function (data, key, iv, options) {
    return new Promise(function (resolve, reject) {
      try {
        var mode = String((options && options.mode) || 'cbc').toLowerCase() === 'gcm' ? 'AES-GCM' : 'AES-CBC';
        var out = crypt({ op: 'aes_decrypt', mode: mode, key: hexOfBytes(b64bytes(key)), iv: hexOfBytes(b64bytes(iv)), data: hexOfBytes(b64bytes(data)) });
        resolve(new TextDecoder().decode(bytesOfHex(out)));
      } catch (e) { reject(String(e && e.message || e)); }
    });
  };
  G.crypto.pbkdf2 = function (password, salt, iterations, keyLength) {
    return new Promise(function (resolve, reject) {
      try {
        var out = crypt({ op: 'pbkdf2', alg: 'SHA256', pass: hexOf(password), salt: hexOfBytes(b64bytes(salt)), iterations: iterations || 10000, bits: (keyLength || 32) * 8 });
        resolve(G.Buffer.from(bytesOfHex(out)).toString('base64'));
      } catch (e) { reject(String(e && e.message || e)); }
    });
  };
  // solveCaptcha(siteKey, url): the token of the site's captcha (Turnstile,
  // hCaptcha or reCAPTCHA), answered in the app's browser on the site's own
  // page: by itself where it can, else by the person waiting. Rejected with
  // why where none came.
  G.solveCaptcha = function (siteKey, url) {
    var id = 'k' + (++G.__nuvio_seq);
    return new Promise(function (resolve, reject) {
      G.__nuvio_pending[id] = { resolve: function (t) { resolve(String(t)); }, reject: function (e) { reject(String(e)); } };
      sendMessage('sky_captcha', JSON.stringify({ id: id, siteKey: String(siteKey || ''), url: String(url || '') }));
    });
  };
  G.CloudStream = { getLanguage: function () { return 'en'; }, getRegion: function () { return 'US'; } };

  // P.A.C.K.E.R.: the script inside, or the same script where it isn't one.
  G.getAndUnpack = function (js) {
    var source = String(js == null ? '' : js);
    try {
      var m = /\}\s*\('([\s\S]*)',\s*([\s\S]*?),\s*(\d+),\s*'([\s\S]*?)'\.split\('\|'\)/.exec(source);
      if (!m) return source;
      var payload = m[1].replace(/\\'/g, "'"), radix = parseInt(m[2], 10), count = parseInt(m[3], 10), words = m[4].split('|');
      if (isNaN(radix)) radix = 36;
      if (words.length !== count) return source;
      var a62 = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';
      var a95 = " !\"#$%&\\'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~";
      var alphabet = radix <= 36 ? null : radix <= 62 ? a62.substring(0, radix) : a95.substring(0, radix);
      var bad = false;
      var out = payload.replace(/\b[a-zA-Z0-9_]+\b/g, function (w) {
        var n;
        if (alphabet === null) {
          n = parseInt(w, radix);
          if (isNaN(n) || n.toString(radix) !== w.toLowerCase().replace(/^0+(?=.)/, '')) { bad = true; return w; }
        } else {
          n = 0; for (var i = 0; i < w.length; i++) n = n * radix + Math.max(0, alphabet.indexOf(w.charAt(i)));
        }
        return n >= 0 && n < words.length && words[n] ? words[n] : w;
      });
      return bad ? source : out;
    } catch (e) { return source; }
  };

  // -------------------------------------------------------------- entities
  function Actor(p) { Object.assign(this, p); }
  function Trailer(p) { Object.assign(this, p); }
  function NextAiring(p) { Object.assign(this, p); }
  function MultimediaItem(p) { Object.assign(this, { type: 'movie', status: 'unknown', playbackPolicy: 'none', isAdult: false, streams: [], syncData: {} }, p); }
  function Episode(p) { Object.assign(this, { season: 0, episode: 0, dubStatus: 'none', playbackPolicy: 'none', streams: [] }, p); }
  function StreamResult(p) {
    p = p || {};
    this.url = p.url; this.source = p.source || 'Auto'; this.quality = p.quality; this.headers = p.headers;
    this.subtitles = p.subtitles; this.drmKid = p.drmKid; this.drmKey = p.drmKey; this.licenseUrl = p.licenseUrl;
  }
  G.Actor = Actor; G.Trailer = Trailer; G.NextAiring = NextAiring;
  G.MultimediaItem = MultimediaItem; G.Episode = Episode; G.StreamResult = StreamResult;

  // ------------------------------------------------------------------ call
  // As SkyStream calls them: the arguments, then a callback; the answer is what the callback is given,
  // or what the function returns. Its callback may come after a promise that gives nothing.
  G.__sky_call = function (name, args) {
    var done = false;
    function answer(res) { if (done) return; done = true; bridge('sky_result', { value: res === undefined ? null : res }); }
    function fail(e) { if (done) return; done = true; bridge('sky_result', { error: String(e && (e.message || e) || 'It failed') }); }
    try {
      var fn = G.__sky_exports && G.__sky_exports[name];
      if (typeof fn !== 'function') fn = G[name];
      if (typeof fn !== 'function') { fail('It has no ' + name); return; }
      var res = fn.apply(null, (args || []).concat([answer]));
      if (res && typeof res.then === 'function') res.then(function (v) { if (v !== undefined) answer(v); }, fail);
      else if (res !== undefined) answer(res);
    } catch (e) { fail(e); }
  };
})();
