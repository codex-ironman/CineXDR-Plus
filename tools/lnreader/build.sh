#!/bin/sh
# Bundles what LNReader's plugins require into the app's files/lnreader.js (MIT libraries: cheerio, htmlparser2,
# dayjs, @noble/ciphers; versions in package.json). Run after changing entry.js or package.json.
set -e
here=$(cd "$(dirname "$0")" && pwd)
cd "$here"
[ -d node_modules ] || npm ci --no-audit --no-fund
out="$here/../../shared/src/commonMain/composeResources/files/lnreader.js"
{
  echo "// What LNReader's plugins require: tools/lnreader/entry.js, with cheerio, htmlparser2, dayjs and @noble/ciphers (MIT)."
  echo "// Made by tools/lnreader/build.sh; not edited by hand."
  ./node_modules/.bin/esbuild entry.js --bundle --format=iife --platform=browser --target=es2020 --minify --legal-comments=none
} > "$out"
echo "$out: $(wc -c < "$out") bytes"
