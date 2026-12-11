# Music sources from a list

Music in CineXDR has Audius, Radio Browser and your own Subsonic server built in. Other sources come from lists added
by address under **Extensions → Music**, as novel plugins do. CineXDR carries none of them: what a list's sources play
is the list's makers' to answer for.

A list is JSON:

```json
{ "name": "My list", "music": [ { "id": "archive", "name": "Internet Archive", "url": "archive.js", "version": 1, "lang": "en", "icon": "https://…", "about": "…" } ] }
```

A source's `url` may be relative to the list's. A source is a CommonJS script. It runs in an engine of its own for
each call, with `fetch`, `URL` and `Buffer` (nuvio.js), and its exports answer, as a promise or a value:

| Call | Answers |
|---|---|
| `home()` | `[ { name, tracks: [Song], items: [Item] } ]` |
| `search(query)` | `{ tracks, albums, artists, playlists, stations }` |
| `page(item)` | `{ item, tracks, about, year, albums, playlists, banner }` |
| `stream(song)` | `{ url, headers }` |
| `lyrics(song)` (optional) | an LRC, plain lines, or `null` |

A Song is `{ id, title, artist, artistId, album, albumId, art, ms, live, keepable, genre }`; an Item is
`{ kind: "Album" | "Artist" | "Playlist" | "Genre" | "Stations", id, name, sub, art }`. `keepable` lets it be
downloaded; a higher `version` updates it when the list is checked.

A link adds a list, and turns on the sources it names (by id or name, or `all`):
`cinexdr://music?url=https%3A%2F%2Fexample.org%2Fmusic%2Flist.json&source=archive`. The app asks first, as lists are code.
Lists and the sources turned on sync between CineXDR devices; each device fetches them itself.

`list.json` and `archive.js` here are an example: the Internet Archive's audio (live concerts, 78s, netlabels), free to
play and keep.
