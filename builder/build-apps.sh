#!/usr/bin/env bash
# Builds the Android and Windows apps in Docker: builder/build-apps.sh [android|windows|all] [--server-url URL]
# The results go to dist/, the signing keys to secrets/. See builder/README.md.
set -euo pipefail
cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/.."
die() { printf '%s\n' "$@" >&2; exit 1; }

what=all url=''
while (($#)); do
    case $1 in
        android | windows | all) what=$1 ;;
        --server-url) url=${2:-} && shift ;;
        *) die "Usage: builder/build-apps.sh [android|windows|all] [--server-url URL]" ;;
    esac
    shift
done
[[ -z $url || $url =~ ^https?://[A-Za-z0-9.-]+(:[0-9]+)?$ ]] || die "'$url' isn't a full address like https://media.example.com"
case $(uname -m) in
    x86_64 | amd64) ;;
    *) die "The apps can only be built on an Intel/AMD (x86_64) machine: Android's build tools don't run on this one." ;;
esac

# The project page, for the links in the apps: FTBTV_REPO_URL, or where this folder was cloned from.
repo=${FTBTV_REPO_URL:-$(git remote get-url origin 2>/dev/null || true)}
repo=${repo/#git@github.com:/https://github.com/} repo=${repo%.git}
[[ $repo =~ ^https://[A-Za-z0-9./_-]+$ ]] || repo=''

mkdir -p dist secrets
chmod 700 secrets
# Only what a build needs is mounted, so the build tools and libraries never see .env.
mounts=()
for d in android desktop design builder LICENSE; do mounts+=(-v "$PWD/$d:/src/$d:ro"); done
docker build --platform linux/amd64 -t ftbtv-builder builder
FTBTV_SERVER_URL=$url FTBTV_REPO_URL=$repo docker run --rm --platform linux/amd64 \
    "${mounts[@]}" -v "$PWD/dist:/out" -v "$PWD/secrets:/secrets" -v ftbtv-builder-cache:/cache \
    -e FTBTV_SERVER_URL -e FTBTV_REPO_URL ftbtv-builder "$what"
echo "Finished files are in dist/. Keep a safe copy of secrets/: apps only accept updates signed with the same keys."
