# CineXDR privacy policy

*Last updated: 7 December 2026*

CineXDR is a free, open-source media player. It has **no accounts, no ads and no analytics**, and it doesn't sell or share anything about you. This page says what it keeps and what it sends, and to whom.

## On your device

Your profiles, Keep watching, My list, collections, downloads, searches and settings are kept on your device only. So are the links each episode last played with (to play it again at once; turn this off under **Settings → Player → Play the last link again**): they are not synced or backed up. Nor is the note of which of your sources, and which hosts' streams, have played for you, kept so those are tried first.

Logins to Trakt, Simkl, AniList and MyAnimeList, and any API keys you enter, are kept on your device, encrypted where the system allows (the Android Keystore on Android). Each profile keeps its own.

## What is sent, and only when you use it

- **Sources you add** (CloudStream extensions, Stremio add-ons, SkyStream plugins, Nuvio scrapers, Mihon and Aniyomi extensions) are made by others. When you browse or play, CineXDR asks their sites what they offer, as a browser would. CineXDR doesn't control those sites. **Open in the browser** (in the manga reader, and on a title's page) opens that site's own page for the chapter or title in your browser, where the site's own rules and cookies apply.
- **Trakt, Simkl, AniList and MyAnimeList**, only if you sign in to them: CineXDR sends them what you watch (the title, the episode, and how far you got) so it is marked on your account there. It also reads your lists there (what you're watching or reading, plan to, have finished, put on hold or dropped, and how far you got) to show them in Library and Keep watching; a copy is kept on your device for that profile, and goes when you sign out. It reads nothing else from your account. Sign out under **Settings → Trackers**, or remove CineXDR's access on the service's own site (for Trakt: [trakt.tv/oauth/authorized_applications](https://trakt.tv/oauth/authorized_applications)).
- **Discord, on Mac and Windows**, while the Discord app is open on the same computer: CineXDR tells it what you watch, read or listen to (the title, episode, chapter or song and its artist, poster or cover, and time), and Discord shows that as your status to people who can see it. It goes only to the Discord app on your computer, which passes it on. On by default; turn it off under **Settings → Watching and history → Show on Discord**.
- **Extensions → Discover** fetches the public lists it reads (CS Asian's, yuzono's for Aniyomi and each kind's own, from GitHub, Stremio's api.strem.io, the community's stremio-addons.net and nuvio-plugin-library.vercel.app, and the lists those name, or the directory you chose instead), as Check for updates does; only the addresses are asked, nothing of yours is sent. What it read is kept on your device for some hours.
- **Explore and title details**: titles and pictures are asked of TMDB and AniList.
- **Trailers**, when you press Trailer on a title's page, or a moment after you open one while **Trailer in the picture** is on (Settings → Appearance → Title page; not on mobile data): its name or IMDb id is sent to IMDb, and where IMDb has none, to TMDB, AniList, Cinemeta or YouTube's search to find one; the trailer itself plays from IMDb or YouTube. A trailer you watch isn't kept in your history or sent to trackers.
- **Skipping intros**: the title and episode are sent to AniSkip and IntroDB to find where intros and credits are.
- **Sending skip times**, only if you turn on **Send skip times** (Settings → Player → Skipping) and then send some from the player: the title's id (MyAnimeList's or IMDb's), the season and episode, the kind (intro, recap or credits) and the times you marked go to AniSkip for anime and to IntroDB for the rest, and are shared there with everyone. AniSkip also gets the source's name, the video's length and a random id this device made for it. IntroDB gets them with your own IntroDB key where you entered one (Settings → Services and keys), so they go in your name; otherwise they go through CineXDR's sync server, which sends them on with CineXDR's key. That server keeps no more than a scrambled form of your internet address for a day, to limit how many one address sends in an hour.
- **Subtitles**: the title is sent to the subtitle services you use (OpenSubtitles, SubDL, SubSource and others), with your own key where you entered one.
- **Torrents**, only if you turn on **Play with peers** (under **Settings → Services and keys**): while a torrent plays, your device downloads it from other people and shares the parts it has with them, and they see its internet address.
- **Debrid services** (Real-Debrid, AllDebrid, TorBox), only if you enter a key for one: the torrent you choose to play is sent to that service, with your key.
- **Reading novels aloud with online voices**, only if you turn on **Online voices** (under **Settings → Novel reader**): the text being read aloud is sent to Microsoft's speech service (the one behind Edge's Read aloud), a sentence at a time, and the speech comes back. Off by default; the device's own voices send nothing.
- **Music**: what you search for, browse and play in Music is asked of Audius and Radio Browser (a station you play is counted there, as it asks), and of your own Subsonic server where you add one (your name and a token made from your password; the password itself where the server can't take a token). For a song's words, its title, artist, album and length are sent to LRCLIB; for a song with no picture, its title and artist to MusicBrainz, and the picture is fetched from the Cover Art Archive. Music sources from lists you add by address are made by others: they are asked as those lists' sites, as extensions are. Liked songs, playlists, artists you follow and what you played lately stay on your device, and go to the sync server encrypted only if sync is on.
- **Updates**: CineXDR asks GitHub, about once a day, whether a newer version is out.
- **Casting to a TV**, only when you press Cast in the player: the TVs on your Wi-Fi are looked for while a video's page is open, and the one you choose is sent the video's address and its title. Where it plays through this device (a site that wants its own headers, torrents, downloads, subtitles), CineXDR answers the TV on your home network for as long as it plays, at an address with a secret in it; nothing goes beyond your network. AirPlay is Apple's own.
- **A proxy**, only if you enter one (Settings → Network → HTTP proxy, on Android, Mac and Windows): what CineXDR fetches and plays goes through it, so whoever runs it sees which sites you reach (and, for sites without https, what is sent). This device and your home network are reached without it. It stays on this device: it isn't synced.

## Backups

A backup is a file saved where you choose; nothing is sent anywhere. Without a password it holds your lists, profiles (with their own pictures and how long each has watched), settings, extensions and TMDB key in plain text, but no sign-ins and no other keys. With a password, the whole file is encrypted (AES-GCM, with a key made from the password by PBKDF2) and it also holds your sign-ins to trackers, media servers and subtitle sites (OpenSubtitles, SubDL, SubSource) and your debrid keys (Real-Debrid, AllDebrid, TorBox). A forgotten password can't be recovered.

## Sync (off unless you turn it on)

Turned on, sync keeps your Keep watching, list, collections, music (liked songs, playlists, artists, what was played lately, and your lists of music sources with those turned on), profiles (with a photo or GIF you chose as a profile's picture, and how long each profile has watched, counted by each device), settings (the category in use and those put away, each category's source, and where your sources show and in what order), search history, API keys, sign-ins to trackers and media servers (with their passwords), media servers and extensions (the directory Discover reads, the addresses of your extension lists, Mihon's and Aniyomi's among them, which extensions are installed from them and the settings you changed in their own screens, Stremio add-ons, Nuvio lists, Live TV playlists, including the text of a playlist added from a file, your Favourites and own groups of channels and which one Home shows), and the names you give your devices, the same on your devices. They are stored on CineXDR's sync server (on Cloudflare) under your sync code; the server keeps only a scrambled form (a hash) of the code. For each of your devices it keeps the name, when it last synced and which of the server's two addresses it used (the old one goes once no app uses it). Everything CineXDR sends there apart from what SkyStream Dev reads (Keep watching and My list of CloudStream sources, profiles) is encrypted with the code before it leaves your device, sign-ins and passwords included. Sync data nobody has used for 6 months is deleted. Turn sync off in **Settings → Sync** to stop; stop on every device and the data is deleted after 6 months.

## Watch party

In a watch party, the people in the room share play, pause, the place in the video, their profile name and picture (one of the app's own: a photo or GIF you chose isn't shared; the app's picture of that profile is shown instead), and the chat; and what plays, with (from CineXDR) the address of the list its extension came from and that extension's name, so that one who hasn't it can install it. These pass through CineXDR's party server (on Cloudflare) while the room is open.

**Announce on Discord**, only when you press it in the party, sends the room's code, your profile name, and the title and episode that plays with its poster (not the source, nor anything of your device) to CineXDR Assistant (on Cloudflare), which posts it in #watch-party on CineXDR's Discord server, where anyone in that server can see it and join. The Assistant keeps, for an hour at most, that the room was announced and how many times your internet address asked, so as to hold back spam; nothing else is kept. A moderator there can take the post down. **Copy invite** only puts a message on your clipboard; its link is a page of CineXDR Assistant's that carries the room's code and nothing else.

## Children

CineXDR isn't made for children under 13 and doesn't knowingly collect anything about them.

## Questions

Ask on [Telegram](https://t.me/streamlah) or in [GitHub Issues](https://github.com/codex-ironman/cinexdr/issues). Changes to this policy are made here, in the open.

CineXDR uses Trakt but is not endorsed or certified by Trakt.
