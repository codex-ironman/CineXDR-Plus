# CineXDR+

Android app (CloudStream extensions + Stremio add-ons player) jo sirf **Portal ki ID/password** se chalta hai.
Saare CloudStream repos, Stremio add-ons aur keys admin **Portal** se set hote hain; app khulte hi aur har 15 minute mein portal se le leta hai.

> Ye app [StreamLah](https://github.com/Latrixz/streamlah) (GPL-3.0) par based hai. GPL-3.0 ke hisaab se is modified app ka source code bhi GPL-3.0 hai: jinko APK do, unhe source bhi milna chahiye (ye repo ya iska link).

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
