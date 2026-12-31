# Plex watch history → ftbtv (optional)

If you also use Plex, this keeps an ftbtv account up to date with what you watch there: watched films and episodes,
and where you stopped in the ones you didn't finish. It also takes over the end-credits times Plex has detected, so
"Up next" appears at the right moment.

- One way only: from Plex to ftbtv. It works on a copy of Plex's database and never writes to Plex.
- It matches titles by TMDB id. Titles Plex has no TMDB id for are skipped.
- Newer progress in ftbtv always wins, and nothing is deleted. Running it again is harmless.
- Newer versions of Plex could change their database; then this stops with an error rather than importing nonsense.

## Set it up

You need bash and python3 on the machine Plex runs on, and a user there that can read Plex's data folder.

1. Copy this folder to that machine, unless it's the same one ftbtv runs on.
2. Create `plex-sync.conf` next to the script:

   ```bash
   FTBTV_USER=alex        # the ftbtv account that gets the history

   # Only if it isn't the usual place on Linux (/var/lib/plexmediaserver/...): the folder that has
   # "Plug-in Support" in it. With Docker it's inside the folder mounted at /config.
   #PLEX_DATA="/srv/plex/config/Library/Application Support/Plex Media Server"

   # Whose history: 1 is the owner of the Plex server. For someone else, see below.
   #PLEX_ACCOUNT=1

   # Only if ftbtv runs on another machine. That user must be able to log in with an ssh key and to use docker.
   #FTBTV_EXEC="ssh alex@media.example.com docker compose --project-directory /home/alex/ftbtv exec -T api"
   ```
3. Try it: `./plex-sync.sh`. The first run prints how many titles it added.
4. Run it every 15 minutes (`crontab -e`):

   ```
   */15 * * * * /path/to/ftbtv/extras/plex-sync/plex-sync.sh >> "$HOME/ftbtv-plex-sync.log" 2>&1
   ```

It does nothing when Plex's database hasn't changed. To stop it, remove the crontab line. What it remembers is in
`~/.local/state/ftbtv-plex-sync/`; delete that folder to send everything again.

## Another Plex user

List the accounts Plex knows:

```bash
python3 - "/var/lib/plexmediaserver/Library/Application Support/Plex Media Server" <<'PY'
import shutil, sqlite3, sys, tempfile
db = sys.argv[1] + "/Plug-in Support/Databases/com.plexapp.plugins.library.db"
with tempfile.TemporaryDirectory() as d:
    shutil.copy(db, d + "/copy.db")
    for row in sqlite3.connect(d + "/copy.db").execute("select id, name from accounts order by id"):
        print(*row)
PY
```

For several people, make one copy of this folder per person, each with its own `plex-sync.conf` and
`STATE_DIR=/some/folder`.

## Permission problems

Plex's data folder belongs to the user `plex`. Either run the cron job as that user (it must then also be able to use
docker, or ssh to the ftbtv machine), or give your own user read access:
`sudo setfacl -R -m u:$USER:rX -m d:u:$USER:rX "/var/lib/plexmediaserver"`.
