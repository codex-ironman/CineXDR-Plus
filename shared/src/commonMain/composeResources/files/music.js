// CineXDR+: what a music source (from a list added by address) is called through. Run after nuvio.js (fetch, URL,
// Buffer) and before the source, whose CommonJS exports (or their default) answer home, search, page, stream, lyrics.
(function () {
  const G = globalThis;
  function bridge(channel, payload) { return G.sendMessage(channel, JSON.stringify(payload === undefined ? {} : payload)); }
  G.__music_call = function (name, args) {
    let done = false;
    const answer = v => { if (done) return; done = true; bridge('sky_result', { value: v === undefined ? null : v }); };
    const fail = e => { if (done) return; done = true; bridge('sky_result', { error: String((e && (e.message || e)) || 'It failed') }); };
    try {
      const m = G.__music_module.exports; const src = (m && m.default) || m;
      const fn = src && src[name];
      if (typeof fn !== 'function') {
        if (name === 'about') { answer({ name: (src && src.name) || null, version: (src && src.version) || null }); return; }
        if (name === 'lyrics') { answer(null); return; }
        fail('No such call: ' + name); return;
      }
      Promise.resolve(fn.apply(src, args || [])).then(answer, fail);
    } catch (e) { fail(e); }
  };
})();
