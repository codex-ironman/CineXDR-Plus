# CineXDR+

Android app (CloudStream extensions + Stremio add-ons player) jo sirf **Portal ki ID/password** se chalta hai.
Saare CloudStream repos, Stremio add-ons aur keys admin **Portal** se set hote hain; app khulte hi aur har 15 minute mein portal se le leta hai.


## Portal (Cloudflare Worker + D1) — ek baar setup

```bash
cd portal
npm i
npx wrangler login
npx wrangler d1 create cinexdr          # jo database_id mile, wrangler.toml mein daalo
npx wrangler d1 execute cinexdr --remote --file=schema.sql
npx wrangler secret put ADMIN_ID        # admin ID
npx wrangler secret put ADMIN_PASSWORD  # admin password
npx wrangler deploy                     # address milega: https://cinexdr-portal.<aap>.workers.dev
```

Portal kholo → admin ID/password se login → **Users** (naya user, block, validity badhana, password, devices reset), **CloudStream repos**, **Stremio add-ons**, **Settings** (Real-Debrid/TorBox/TMDB keys, sources lock, message).

## APK banana (GitHub Actions)

1. Repo → Settings → Secrets and variables → Actions → **Variables** → `PORTAL_URL` = portal ka address.
2. Actions → **Build CineXDR+ APK** → Run workflow. APK **Releases** mein milega (arm64-v8a zyada phones ke liye).

## App kaise kaam karta hai

- Pehli screen: User ID + Password (portal se banaye hue).
- Blocked / expired ID → app turant sign-out karke login screen dikhata hai.
- Device limit: har user ke liye portal mein (default 1 device). "Reset devices" se naya phone allow hota hai.
- Internet na ho to 3 din tak (validity ke andar) app chalta rahega.
- Settings → Account mein ID, validity aur Sign out.

Code: `shared/src/commonMain/kotlin/Portal.kt` (app side), `portal/` (server + admin panel).

## Music & YouTube

- **YouTube Music** (Music tab, built in): home, search, albums, artists, playlists, radio after the last song. Reading YouTube Music's answers and the music interface follow [BitChord](https://github.com/kushagrasinghx/BitChord) (GPL-3.0).
- **YouTube streams**: BitChord's PO-token WebView and stream resolver, with [InnerTubeX](https://github.com/MetrolistGroup/innertubex) (GPL-3.0), in `shared/src/androidMain/kotlin/yt/`.
- **YouTube video**: the visionOS-client idea from [OpenTubeX](https://github.com/OpenTubeX/OpenTubeX) (AGPL-3.0); our own code.
- **YouTube** (its own category in the switcher): search and subjects; videos play in the app's player through [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0).
