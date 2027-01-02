# Let Claude pick what to watch next

Once a week, Claude looks at what you've watched and fills rows at the top of your Home: "Picked for you", "Picked for
the family", and one for the time of year. Every app shows them. Opening a title says why it was picked
(in the web app, and in the other apps from version 1.3.0).

It's optional, and off until you do the steps below. ftbtv itself never contacts Claude: a small script on your server
does, with your own Claude account.

**What you need:** ftbtv 1.3.0 or newer, a Claude plan that includes [Claude Code](https://claude.com/claude-code), and
python3. Each run uses a little of your plan's limit.

**What leaves your server:** the titles you've watched with the date, your watchlist and your notes go to Anthropic. No
names, keys or links do.

## Set it up

Do this on the machine ftbtv runs on, as the user who runs `docker compose`.

**1. Install Claude Code and sign in.** Follow [its instructions](https://code.claude.com/docs/en/setup), then run
`claude` once and sign in. On a server without a screen it shows a link to open on another device. Check it:

```bash
claude -p "Say hello"
```

**2. Get the script.** In the folder with your `docker-compose.yml` (skip this if you cloned the repository):

```bash
mkdir -p extras/agent-picks
curl -fsSL https://raw.githubusercontent.com/fazdamoa/ftbtv/main/extras/agent-picks/agent_picks.py -o extras/agent-picks/agent_picks.py
chmod +x extras/agent-picks/agent_picks.py
```

**3. Say whose Home it's for.** Create `extras/agent-picks/agent-picks.conf`:

```bash
FTBTV_USER=alex        # your ftbtv username
COUNTRY="the UK"       # for holidays and what's available
#MIN_RATING=65         # lowest Rotten Tomatoes score, in %
```

With `MDBLIST_API_KEY` in ftbtv's `.env`, titles are checked against Rotten Tomatoes; without it, against TMDB's score.

**4. Try it.** The first command only prints Claude's ideas. The second puts them on your Home; refresh the app to see
them. Each takes a minute or two.

```bash
./extras/agent-picks/agent_picks.py --dry-run
./extras/agent-picks/agent_picks.py
```

**5. Run it every week.** Type `crontab -e` and add this line with your own folder, for Mondays at 20:00. `PATH` must
include the folder that `command -v claude` shows:

```
0 20 * * 1 PATH=$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin /home/alex/ftbtv/extras/agent-picks/agent_picks.py >> $HOME/ftbtv-agent-picks.log 2>&1
```

## New picks at the press of a button, and "What do you feel like watching?"

Optional, and needs ftbtv 1.4.0 or newer. Add a second line to `crontab -e`:

```
* * * * * PATH=$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin /home/alex/ftbtv/extras/agent-picks/agent_picks.py --listen >> $HOME/ftbtv-agent-picks.log 2>&1
```

Home in the web app then has a **New picks** button next to "Picked for you". Pressing it does the weekly run right away, which
takes a few minutes, at most 5 times a day.

Above it is "What do you feel like watching?" with Action, Comedy, Horror and so on. Claude picks a row of that kind from
what you've watched, in a minute or two, at most 10 times a day. It stays until the next mood or the next full run.

The script keeps one connection to ftbtv open and waits there, so nothing
has to be reachable from outside. Cron only starts it again when it has ended.

## Tell it what you like

Write it in your own words in `~/.local/state/ftbtv-agent-picks/notes-alex.txt` (with your username):

```
Saw Paddington 2 at the cinema, loved it.
No horror. More comedies, please.
```

Claude reads it every time. The same folder remembers what was suggested, so nothing comes back within 6 weeks.

The rows, how many titles they have and what Claude is asked are at the top of the script and in `build_prompt()`. To try a
mood without changing anything: `./extras/agent-picks/agent_picks.py --dry-run --mood Horror`.

## More

- **Several people:** run it once for each: `FTBTV_USER=sam ./extras/agent-picks/agent_picks.py`. Ask them first, since
  what they watch goes to Anthropic.
- **Claude Code on another machine:** put the script there, and in `agent-picks.conf` how to reach ftbtv. That user must
  be able to log in with an ssh key and to use docker:
  `FTBTV_EXEC="ssh alex@media.example.com docker compose --project-directory /home/alex/ftbtv exec -T api"`
- **You also watch in Plex:** [plex-sync](../plex-sync/README.md) brings that history in, so Claude knows about it.
- **Stop:** remove the crontab line. The rows go away after 30 days, or at once with
  `echo '{"rows": []}' | docker compose exec -T api ftbtv import-picks /dev/stdin --user alex`.
- **Another AI, or your own script:** the format is in [docs/guides/agent-picks.md](../../docs/guides/agent-picks.md).

## If it doesn't work

| Message | What to do |
|---|---|
| `invalid choice: 'agent-next'` | `--listen` needs ftbtv 1.4.0: update as below |
| No **New picks** or mood buttons | the `--listen` line isn't running: look in the log. It can take a minute to appear |
| `invalid choice: 'export-viewing'` | ftbtv is older than 1.3.0: `docker compose pull && docker compose up -d` |
| `No such file or directory: 'claude'` | add the folder from `command -v claude` to `PATH`, in the crontab too |
| `claude failed` | run `claude` and sign in again, or your plan's limit is used up: try later |
| `No such user` | `FTBTV_USER` must be your ftbtv username |
| `Nothing watched yet` | watch something first, or bring in your Plex history |
