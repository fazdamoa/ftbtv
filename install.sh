#!/usr/bin/env bash
# Optional: does the first install for you. It's the same as the quick start in the README: makes a folder "ftbtv" with
# docker-compose.yml and .env in it, asks for your two keys and the address, starts the server and makes your account.
# It changes nothing outside that folder, and you never need it again afterwards.
set -euo pipefail

REPO=https://raw.githubusercontent.com/fazdamoa/ftbtv/main
die() { printf '%s\n' "$@" >&2; exit 1; }

command -v curl >/dev/null || die "curl isn't installed."
docker compose version >/dev/null 2>&1 || die "Docker with the Compose plugin is needed: https://docs.docker.com/engine/install/"
docker info >/dev/null 2>&1 || die "Can't talk to Docker. Is it running, and may you use it? Otherwise try with sudo."

[[ -f docker-compose.yml && -f .env.example ]] || { mkdir -p ftbtv && cd ftbtv; } # or inside a clone of the repository
[[ ! -e .env ]] || die "$PWD/.env already exists, so this server is set up. Edit that file, then: docker compose up -d"
[[ -f docker-compose.yml ]] || curl -fsSL -o docker-compose.yml "$REPO/docker-compose.yml"

ask() { # ask VARIABLE "question" [default]
    local answer=''
    while [[ -z $answer ]]; do
        read -r -p "$2${3:+ [$3]}: " answer </dev/tty
        answer=${answer:-${3:-}}
        answer=${answer//[[:space:]]/}
        [[ $answer != *[\'\"\$\\\`#]* ]] || { echo "That has characters it can't have. Copy it again." && answer=''; }
    done
    printf -v "$1" '%s' "$answer"
}

torbox='' tmdb='' url='' name=''
ip=$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p') || ip=''
ask torbox "TorBox API key (https://torbox.app/settings)"
ask tmdb "TMDB API key (https://www.themoviedb.org/settings/api)"
echo "The address you'll type into the apps. At home: http://<this machine>:8000. With a domain: https://your.domain"
ask url "Address" "http://${ip:-localhost}:8000"
[[ $url == http://* || $url == https://* ]] || die "The address has to start with http:// or https://"
ask name "User name for your account"

(
    umask 077
    printf '%s\n' "# All settings: https://github.com/fazdamoa/ftbtv/blob/main/docs/configuration.md" \
        "TORBOX_API_KEY=$torbox" "TMDB_API_KEY=$tmdb" "PUBLIC_BASE_URL=$url" >.env
)
docker compose up -d
for i in {1..60}; do
    ! docker compose exec -T api python -m app.healthcheck 2>/dev/null || break
    ((i < 60)) || die "It didn't start. This says why: docker compose logs api"
    sleep 2
done
echo "Choose a password for $name (at least 10 characters)."
until docker compose exec api ftbtv create-admin "$name" </dev/tty; do sleep 1; done

echo
echo "Done. The web app is at $url, and $url/get has the apps."
echo "Settings are in $PWD/.env"
