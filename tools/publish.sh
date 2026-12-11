#!/bin/sh
# Puts this commit's files on GitHub (codex-ironman/cinexdr) as one new commit on main, by codex-ironman.
# The history here stays here: GitHub only ever gets snapshots.   sh tools/publish.sh ["message"]
set -eu
cd "$(dirname "$0")/.."
REPO=codex-ironman/cinexdr
git remote get-url public >/dev/null 2>&1 || git remote add public "https://github.com/$REPO.git"
[ -z "$(git status --porcelain --untracked-files=no)" ] || { echo "commit first: there are changes" >&2; exit 1; }
MSG="${1:-$(git log -1 --format=%s)}"
export GIT_AUTHOR_NAME=codex-ironman GIT_AUTHOR_EMAIL=markey87@gmail.com GIT_COMMITTER_NAME=codex-ironman GIT_COMMITTER_EMAIL=markey87@gmail.com
P=$(git ls-remote public refs/heads/main | cut -f1)
if [ -n "$P" ]; then git fetch -q public main; S=$(printf '%s\n' "$MSG" | git commit-tree "HEAD^{tree}" -p "$P")
else S=$(printf '%s\n' "$MSG" | git commit-tree "HEAD^{tree}"); fi
git push public "${S}:refs/heads/main"
echo "published $(git rev-parse --short "$S") to $REPO"
