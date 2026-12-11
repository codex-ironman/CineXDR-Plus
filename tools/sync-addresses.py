"""Reads what tools/sync-addresses.sh asked the sync database (wrangler's --json) and says it plainly."""
import json, sys, time

days = sys.argv[1] if len(sys.argv) > 1 else "30"
rows = json.load(sys.stdin)[0]["results"]
kinds = {"android_tv": "Android TV", "android": "Android", "iphone": "iPhone/iPad", "mac": "Mac", "windows": "Windows", "linux": "Linux"}
print(f"Devices seen in the last {days} days, by the address they sync with:")
for r in rows:
    ago = (time.time() * 1000 - (r["last"] or 0)) / 60000
    other = r["devices"] - sum(r[k] or 0 for k in kinds)
    has = ", ".join([f"{name} {r[k]}" for k, name in kinds.items() if r[k]] + ([f"other {other}"] if other else []))
    print(f"  {r['address']:8} {r['devices']:5}   ({has or '-'}; the latest {ago:.0f} min ago)")
old = sum(r["devices"] for r in rows if r["address"] == "old")
print("Nobody is on the old address: it can be retired." if old == 0 else f"{old} still on the old address: not yet.")
