# Picks by Claude (optional)

Once a week, Claude looks at what you've watched and fills rows at the top of your Home: "Picked for you", "Picked for
the family", and one for the time of year. Opening a title in the web app shows why it was picked.

It runs outside ftbtv and uses your own [Claude Code](https://claude.com/claude-code) login. To use another agent, see
[docs/guides/agent-picks.md](../../docs/guides/agent-picks.md).

**What leaves your server:** the titles you've watched with the date, your watchlist and your notes go to Anthropic. No names, keys or
links do.

## Set it up

You need python3 and Claude Code (`claude`, signed in) on a machine that can reach ftbtv's container.

1. Create `agent-picks.conf` next to the script:

   ```bash
   FTBTV_USER=alex        # whose Home

   #COUNTRY="the UK"      # for holidays and what's available
   #MIN_RATING=65         # lowest Rotten Tomatoes score, in %. Most useful with MDBLIST_API_KEY on the server

   # Only if ftbtv runs on another machine. That user must be able to log in with an ssh key and to use docker.
   #FTBTV_EXEC="ssh alex@media.example.com docker compose --project-directory /home/alex/ftbtv exec -T api"
   ```
2. See what Claude would pick: `./agent_picks.py --dry-run`. It takes a few minutes.
3. Run it every Monday evening (`crontab -e`; `PATH` must include the folder `claude` is in):

   ```
   0 20 * * 1 PATH=$HOME/.local/bin:/usr/bin:/bin /path/to/ftbtv/extras/agent-picks/agent_picks.py >> "$HOME/ftbtv-agent-picks.log" 2>&1
   ```

Tell it more in `~/.local/state/ftbtv-agent-picks/notes-alex.txt`, in your own words: "Saw Paddington 2 at the cinema,
loved it. No horror." The same folder remembers what was suggested, so nothing comes back within 12 weeks.

For several people, run it once per person: `FTBTV_USER=sam ./agent_picks.py`.

To stop, remove the crontab line. The rows go away after 30 days, or at once with
`echo '{"rows": []}' | docker compose exec -T api ftbtv import-picks /dev/stdin --user alex`.
