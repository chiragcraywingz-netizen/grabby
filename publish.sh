#!/usr/bin/env bash
# Build a new version, then publish it. Phones with Grabby pick it up by themselves.
# Usage: bash publish.sh 1.0.1 "What changed"
set -e
cd "$(dirname "$0")"
v=$1; notes=$2
[ -n "$v" ] && [ -n "$notes" ] || { echo 'Usage: bash publish.sh 1.0.1 "What changed"'; exit 1; }
git() { "/c/Program Files/Git/cmd/git.exe" -c credential.helper= -c credential.helper=manager "$@"; }
if [ -n "$(git ls-remote origin "refs/tags/v$v")" ]; then echo "Version $v is already out."; exit 1; fi
bash release.sh "$v"
git add -A; git diff --cached --quiet || git commit -q -m "Grabby $v"
git push -q origin main
# The APKs travel on their own branch, so they never weigh down the source history.
export GIT_INDEX_FILE=.git/release-index; rm -f .git/release-index
put() { git update-index --add --cacheinfo "100644,$1,$2"; }
put "$(git hash-object -w .github/release-upload.yml)" .github/workflows/release.yml
put "$(printf '%s' "$v" | git hash-object -w --stdin)" VERSION
put "$(printf '%s\n' "$notes" | git hash-object -w --stdin)" NOTES.md
for f in release/grabby-"$v"-*.apk; do put "$(git hash-object -w "$f")" "$(basename "$f")"; done
c=$(git commit-tree "$(git write-tree)" -m "Release $v"); rm -f .git/release-index; unset GIT_INDEX_FILE
git push -q -f origin "$c:refs/heads/release-upload"
echo "Sent $v. It appears under Releases in about a minute."
