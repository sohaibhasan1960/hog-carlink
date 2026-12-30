#!/usr/bin/env bash
# Published release check (docs/RUNBOOK.md, CAPA-4): both APK names are there with the same content, and the tests passed
# for the released commit. Read-only. Usage: tools/release_check.sh v4.1.1-hog.75   (needs gh)
set -euo pipefail
tag="${1:?tag}"
repo="${REPO:-sohaibhasan1960/hog-carlink}"
rel="$(gh api "repos/$repo/releases/tags/$tag")"
if [ "$(jq -r .prerelease <<<"$rel")" = true ]; then echo "$tag: prerelease, skipped"; exit 0; fi
bad=0
digest() { jq -r --arg n "$1" '.assets[] | select(.name == $n) | .digest // "no-digest"' <<<"$rel"; }
own="$(digest "hog-carlink-${tag#v}.apk")"
share="$(digest HOG-CarLink.apk)"
[ -n "$own" ] || { echo "MISSING hog-carlink-${tag#v}.apk: the in-app update has no file"; bad=1; }
[ -n "$share" ] || { echo "MISSING HOG-CarLink.apk: the share link in the app gives 404"; bad=1; }
if [ -n "$own" ] && [ -n "$share" ] && [ "$own" != "$share" ]; then echo "DIFFERENT files: $own / $share"; bad=1; fi
sha="$(gh api "repos/$repo/commits/$tag" --jq .sha)"
ok="$(gh api "repos/$repo/actions/workflows/tests.yml/runs?head_sha=$sha&status=success" --jq .total_count)"
[ "$ok" -gt 0 ] || { echo "NO successful tests run for ${sha:0:8}: released before the tests passed"; bad=1; }
[ "$bad" = 0 ] && echo "$tag: ok"
exit "$bad"
