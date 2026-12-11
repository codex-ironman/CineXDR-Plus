#!/bin/sh
# How many devices still sync by the old address (skystream-sync), and how many by the new (streamlah-sync), of those
# seen in the last 30 days (by default; ./tools/sync-addresses.sh 7 for a week). The old one can be retired once its
# count is 0, or near it. "unknown": not seen since the address began to be noted (2026-12-09); they show at their next sync.
# Counts and kinds of device only: no names, no codes.
set -e
DAYS="${1:-30}"
cd "$(dirname "$0")/../sync"
# Names are kept as the apps send them, URL-encoded ("Android%20TV%20%C2%B7%20CineXDR…"); one renamed by its person is "other".
Q="SELECT COALESCE(via, 'unknown') AS address, COUNT(*) AS devices,
  SUM(name LIKE 'Android\%20TV%' ESCAPE '\\') AS android_tv,
  SUM(name LIKE 'Android\%20\%C2\%B7%' ESCAPE '\\') AS android,
  SUM(name LIKE 'iPhone%' OR name LIKE 'iPad%') AS iphone, SUM(name LIKE 'Mac\%20%' ESCAPE '\\') AS mac,
  SUM(name LIKE 'Windows\%20%' ESCAPE '\\') AS windows, SUM(name LIKE 'Linux\%20%' ESCAPE '\\') AS linux, MAX(last_seen) AS last
  FROM devices WHERE last_seen > (strftime('%s','now') - ${DAYS} * 86400) * 1000 GROUP BY address ORDER BY address"
npx -y wrangler d1 execute skystream-sync --remote --json --command "$Q" | python3 ../tools/sync-addresses.py "$DAYS"
