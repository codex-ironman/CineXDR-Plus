#!/bin/sh
# The GitHub release for AppVersion.kt's version: dist/v<version>/ (tools/release.sh), its screenshots
# and NOTES.md. Marked latest: that is what the app's updater and CineXDR Assistant read.
#   sh tools/publish-release.sh
set -eu
cd "$(dirname "$0")/.."
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
D="dist/v$V"
[ -f "$D/NOTES.md" ] || { echo "write $D/NOTES.md first" >&2; exit 1; }
TITLE="CineXDR $(echo "$V" | sed 's/-beta\./ beta /; s/-rc\./ RC /')"
# Screenshots only where the release has some (a fixes-only one may not).
set -- "$D"/streamlah-* "$D"/SHA256SUMS.txt
for f in "$D"/screenshot-*; do [ -e "$f" ] && set -- "$@" "$f"; done
gh release create "v$V" --repo codex-ironman/cinexdr --title "$TITLE" --notes-file "$D/NOTES.md" --latest --target main "$@"
# An upload can fail without stopping gh: each file is checked, and any missing one sent again.
for f in "$@"; do
  n=$(basename "$f")
  gh release view "v$V" --repo codex-ironman/cinexdr --json assets -q ".assets[].name" | grep -qx "$n" || gh release upload "v$V" "$f" --repo codex-ironman/cinexdr --clobber
done
gh release view "v$V" --repo codex-ironman/cinexdr --json assets -q '.assets[] | "\(.name) \(.state)"'
# The notes as Discord messages, beside NOTES.md: one, or several cut between sections when long.
python3 tools/discord.py "$D/NOTES.md"
