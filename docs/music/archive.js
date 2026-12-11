// A music source for CineXDR: the Internet Archive's audio (archive.org), free to stream and download.
// An example of what a list's source answers (see shared/src/commonMain/kotlin/MusicPlugins.kt). An item of the
// Archive is an album; its audio files are its songs.

const API = 'https://archive.org';
const AUDIO = /\.(mp3|ogg|flac|m4a)$/i;

async function get(url) {
  const r = await fetch(url, { headers: { Accept: 'application/json' } });
  if (!r.ok) throw new Error('archive.org answered ' + r.status);
  return r.json();
}

function album(doc) {
  return { kind: 'Album', id: doc.identifier, name: [].concat(doc.title || doc.identifier)[0],
    sub: doc.creator ? [].concat(doc.creator)[0] : (doc.year ? String(doc.year) : null),
    art: API + '/services/img/' + encodeURIComponent(doc.identifier) };
}

async function find(q, sort, rows) {
  const url = API + '/advancedsearch.php?q=' + encodeURIComponent(q) + '&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=year'
    + (sort ? '&sort[]=' + encodeURIComponent(sort) : '') + '&rows=' + (rows || 24) + '&output=json';
  const o = await get(url);
  return ((o.response && o.response.docs) || []).map(album);
}

function seconds(t) {
  if (!t) return 0;
  if (/^[\d.]+$/.test(String(t))) return Math.round(parseFloat(t) * 1000);
  const p = String(t).split(':').map(Number); let s = 0; for (const x of p) s = s * 60 + x; return s * 1000;
}

module.exports = {
  name: 'Internet Archive',

  async home() {
    const [live, old, net] = await Promise.all([
      find('collection:(etree) AND mediatype:(etree)', 'downloads desc'),
      find('collection:(georgeblood) AND mediatype:(audio)', 'downloads desc'),
      find('collection:(netlabels) AND mediatype:(audio)', 'downloads desc'),
    ]);
    return [
      { name: 'Live concerts', items: live },
      { name: '78 RPM records', items: old },
      { name: 'Netlabels', items: net },
    ];
  },

  async search(query) {
    return { albums: await find('(' + query + ') AND mediatype:(audio)', 'downloads desc', 30) };
  },

  async page(item) {
    const o = await get(API + '/metadata/' + encodeURIComponent(item.id));
    const m = o.metadata || {};
    const art = API + '/services/img/' + encodeURIComponent(item.id);
    const files = (o.files || []).filter(f => AUDIO.test(f.name) && (f.source === 'original' || /MP3/i.test(f.format || '')));
    // One copy of each song: the MP3 where there are several.
    const seen = new Map();
    for (const f of files) {
      const stem = f.name.replace(/\.[^.]+$/, '').replace(/_vbr$/i, '');
      const was = seen.get(stem);
      if (!was || /mp3$/i.test(f.name) && !/mp3$/i.test(was.name)) seen.set(stem, f);
    }
    const tracks = [...seen.values()]
      .sort((a, b) => (parseInt(a.track) || 0) - (parseInt(b.track) || 0) || a.name.localeCompare(b.name))
      .map(f => ({ id: item.id + '/' + f.name, title: f.title || f.name.replace(/\.[^.]+$/, ''), artist: f.creator || f.artist || [].concat(m.creator || [])[0] || null,
        album: [].concat(m.title || item.name)[0], albumId: item.id, art, ms: seconds(f.length), keepable: true }));
    return { item: { kind: 'Album', id: item.id, name: [].concat(m.title || item.name)[0], sub: [].concat(m.creator || [])[0] || null, art },
      tracks, about: m.description ? String([].concat(m.description)[0]).replace(/<[^>]+>/g, ' ').slice(0, 400) : null,
      year: m.year ? parseInt(m.year) : (m.date ? parseInt(String(m.date)) : null), banner: art };
  },

  async stream(song) {
    const slash = song.id.indexOf('/');
    const id = song.id.slice(0, slash), file = song.id.slice(slash + 1);
    return { url: API + '/download/' + encodeURIComponent(id) + '/' + file.split('/').map(encodeURIComponent).join('/') };
  },
};
