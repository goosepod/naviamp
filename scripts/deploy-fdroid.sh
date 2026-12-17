#!/usr/bin/env bash
set -euo pipefail
source_root=$(cd "$(dirname "$0")/.." && pwd)
export FDROID_KNOWN_HOSTS="$source_root/packaging/fdroid/github-known-hosts"
: "${FDROID_DEPLOY_KEY_PATH:?expected the distribution repository deploy key}"
export GIT_SSH_COMMAND='ssh -i "$FDROID_DEPLOY_KEY_PATH" -o IdentitiesOnly=yes -o IdentityAgent=none -o StrictHostKeyChecking=yes -o UserKnownHostsFile="$FDROID_KNOWN_HOSTS"'
cd "${1:?expected the verified public snapshot directory}"
test -s fdroid/repo/entry.jar
test ! -e .git
touch .nojekyll
cat > index.html <<'HTML'
<!doctype html>
<html lang="en"><meta charset="utf-8"><title>Naviamp on F-Droid</title>
<meta http-equiv="refresh" content="0; url=fdroid/repo/">
<a href="fdroid/repo/">Open the Naviamp F-Droid repository</a></html>
HTML
# Publish only the generated distribution branch. A lease refuses concurrent replacement.
git init --quiet --initial-branch=gh-pages
git remote add distribution git@github.com:goosepod/naviamp-fdroid.git
previous=$(git ls-remote distribution refs/heads/gh-pages)
git add -- .nojekyll index.html fdroid/repo
git -c user.name='Naviamp release publisher' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
  commit --quiet -m 'Publish verified stable Android releases'
git push --force-with-lease="refs/heads/gh-pages:${previous%%[[:space:]]*}" distribution HEAD:refs/heads/gh-pages
