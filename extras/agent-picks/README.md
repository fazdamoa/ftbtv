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
#MIN_RATING=65         # check scores too: the lowest Rotten Tomatoes score, in %
#EVERYONE=1            # show the rows to every account; the reasons then don't say what you've watched
#MODEL=sonnet          # which Claude; opus is slower and uses more of your plan
```

Claude judges for itself what's good. With `MIN_RATING`, ftbtv also checks each title: against Rotten Tomatoes if
`MDBLIST_API_KEY` is in its `.env`, otherwise against TMDB's score.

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

## What do you feel like watching?

Optional, and needs ftbtv 1.5.0 or newer (the Android and Windows apps: 1.4.0). Home then asks this, with Action, Comedy,
Horror and so on, and choosing one shows 12 titles at once. Claude prepares them every night; add this to `crontab -e`:

```
30 5 * * * PATH=$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin /home/alex/ftbtv/extras/agent-picks/agent_picks.py --moods >> $HOME/ftbtv-agent-picks.log 2>&1
```

Everyone on the server sees them. They're chosen from `FTBTV_USER`'s history, but never say what that person watched.

## New picks at the press of a button

Optional, and needs ftbtv 1.6.0 or newer. Add this line too:

```
* * * * * PATH=$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin /home/alex/ftbtv/extras/agent-picks/agent_picks.py --listen >> $HOME/ftbtv-agent-picks.log 2>&1
```

Home then has a **New picks** button next to "Picked for you", or on a TV left of the moods. Pressing it shows new rows at once, at most 5
times a day: Claude always has the next set ready, and starts on another when it's used. The script keeps one connection to ftbtv open and waits there, so nothing has to be reachable from
outside. Cron only starts it again when it has ended.

## Tell it what you like

Write it in your own words in `~/.local/state/ftbtv-agent-picks/notes-alex.txt` (with your username):

```
Saw Paddington 2 at the cinema, loved it.
No horror. More comedies, please.
```

Claude reads it every time. The same folder remembers what was suggested, so nothing comes back within 6 weeks.

The rows, how many titles they have and what Claude is asked are at the top of the script and in `build_prompt()`. To see
the moods without changing anything: `./extras/agent-picks/agent_picks.py --dry-run --moods`.

## More

- **Several people:** set `EVERYONE=1` for the same rows for all, from `FTBTV_USER`'s history. Or run it once for each: `FTBTV_USER=sam ./extras/agent-picks/agent_picks.py`. Ask them first, since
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
| `invalid choice: 'agent-next'`, `unrecognized arguments` | `--listen` needs ftbtv 1.6.0, `--moods` and `EVERYONE` 1.5.0: update as below |
| No **New picks** button | the `--listen` line isn't running: look in the log. It can take a minute to appear |
| `invalid choice: 'export-viewing'` | ftbtv is older than 1.3.0: `docker compose pull && docker compose up -d` |
| `No such file or directory: 'claude'` | add the folder from `command -v claude` to `PATH`, in the crontab too |
| `claude failed` | run `claude` and sign in again, or your plan's limit is used up: try later |
| `No such user` | `FTBTV_USER` must be your ftbtv username |
| `Nothing watched yet` | watch something first, or bring in your Plex history |
