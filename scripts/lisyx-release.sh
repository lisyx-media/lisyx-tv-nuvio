#!/usr/bin/env bash
# Publish a Lisyx TV update that installed apps pick up by themselves.
#
#   scripts/lisyx-release.sh 0.1.0-beta.2   # beta channel  (GitHub pre-release)
#   scripts/lisyx-release.sh 0.1.0          # stable channel (both channels see it)
#
# Writes version.properties, commits "Release Lisyx TV vX", tags vX and pushes both.
# GitHub Actions (.github/workflows/lisyx-release.yml) then builds the signed APKs and
# publishes the release on lisyx-media/lisyx-tv-nuvio. Follow it in the Actions tab.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

version="${1:-}"
if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-beta\.[0-9]+)?$ ]]; then
  echo "Usage: $0 <X.Y.Z | X.Y.Z-beta.N>" >&2
  exit 1
fi
tag="v$version"
channel="stable"
[[ "$version" == *-beta.* ]] && channel="beta"

if [[ -n "$(git status --porcelain --untracked-files=no)" ]]; then
  echo "Commit or stash your changes first." >&2
  exit 1
fi
git fetch -q --tags origin
if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then
  echo "Tag $tag already exists." >&2
  exit 1
fi

branch="$(git rev-parse --abbrev-ref '@{upstream}' | sed 's#^origin/##')"
printf '# Lisyx TV version, set by scripts/lisyx-release.sh. A -beta.N suffix ships on the beta channel only.\nLISYX_VERSION_NAME=%s\n' "$version" > version.properties
git add version.properties
git diff --cached --quiet || git commit -q -m "Release Lisyx TV $tag"
git tag -a "$tag" -m "Lisyx TV $tag"
git push -q origin "HEAD:$branch"
git push -q origin "$tag"

echo "==> $tag pushed ($channel channel). GitHub Actions now builds and publishes it:"
echo "    https://github.com/lisyx-media/lisyx-tv-nuvio/actions/workflows/lisyx-release.yml"
