# Design notes

Why things are the way they are. Short, and only the choices somebody could reasonably question. Add one when you make
such a choice, and change it when it no longer holds.

1. **Video goes straight from TorBox to the device.** TorBox's servers are fast (around 100 MB/s on one connection),
   support seeking, and don't tie a link to one address. Passing video through the server would need far more
   bandwidth than most people have at home, and gain nothing.
2. **Apps get a signed link to the server, not a TorBox link.** `/s/<token>` answers with a redirect to a fresh TorBox
   link. TorBox links expire; players open the address again whenever they seek or reconnect, so this way they never
   notice. It also lets the server cut off a session, or put a missing torrent back.
3. **Devices can see the TorBox key, and the project says so.** TorBox's links only work with the account's key in them.
   The alternatives are passing all video through the server (see 1) or a TorBox account per person. So: invite only
   people you trust, and change the key when that changes.
4. **You can play anything TMDB knows, not just a library.** Browsing passes through to TMDB. A title is only stored
   once somebody opens, plays or saves it.
5. **The best release is the best one *this device* can play as it is.** No converting on the server: it would need a
   strong machine and lose quality. The device says what it can handle, and the server picks accordingly, so a phone and
   a 4K TV get different files for the same film.
6. **Python for the server.** The libraries that understand release names (PTT and RTN) only exist there, and Comet
   uses the same ones.
7. **SQLite.** One server, a handful of people, a few thousand rows. A backup is one file.
8. **Comet for searching, and Torrentio as well.** Comet gathers many sources and remembers results. When asked for plain
   torrents, it leaves out season packs whose name has no episode number, so shows that exist mostly as packs would find
   nothing. Torrentio returns those, including which file is the episode. Search sources sit behind a small interface
   (`server/app/acquisition/providers`), so more can be added.
9. **The server only ever adds to TorBox.** It never deletes, pauses or changes anything, because the account may be used
   by other programs too. When a torrent disappears, it's added again from its hash.
10. **One Android app with two interfaces.** TV (Compose for TV) and phone (Material 3) share everything below the
    screens. One file to install and update.
11. **ExoPlayer with Jellyfin's FFmpeg decoder on Android.** It plays TrueHD and DTS on devices that can't, without
    building FFmpeg ourselves. With a receiver connected, the TV app passes the sound on untouched. The decoder is
    GPL-3.0, and so is this project.
12. **No dependency injection framework in the apps.** One hand-written container is enough, and builds stay light.
13. **Windows: Compose for Desktop and libmpv.** It compiles the Android app's shared core rather than copying it, so the
    two can't drift apart. libmpv plays practically everything, so a PC gets the best version its screen can show. Video
    has its own window with the controls in a transparent one on top; a setting falls back to mpv's own controls if that
    misbehaves on some PC.
14. **The Windows installer is per user and unsigned.** Per user, so no administrator is needed and the app can update
    itself. Unsigned, because certificates cost money every year; Windows asks once.
15. **iPad and iPhone get a web app.** An iOS app needs a Mac, a yearly fee and Apple's approval. Safari can't open MKV
    files, so the web app repacks them into MP4 on the device while playing (with
    [Mediabunny](https://mediabunny.dev), without re-encoding). It costs the server nothing, but it can only play
    formats the browser itself can decode.
16. **The web app has no build step.** Plain JavaScript modules, a strict content security policy, no inline script. Files
    are served under an address with a hash of their content, so browsers can cache them forever and still get an update
    at once.
17. **The apps are the same for everyone and ask for a server address.** That's what makes ready-made builds possible.
    They get updates from the server they belong to, not from GitHub, so an app is never newer than its server.
18. **Plain http only on your own network.** Without HTTPS, passwords and the TorBox key would be readable on the way. The
    apps refuse http to anything but local addresses, and there's no switch to turn that off.
19. **Proxy headers are ignored until you say otherwise.** Sign-in limits depend on the visitor's address, and one wrongly trusted
    header makes them useless. The worst that a forgotten setting does is that everybody behind a proxy shares one limit.
20. **Comet is pinned by digest.** Its author publishes moving tags only, so `latest` could change under a running server.
    The pinned build is one this version of the server is known to work with.
21. **The compose file only runs ftbtv.** How it's reached from outside differs for everyone, and many people already have a proxy.
    So Cloudflare, Caddy and the like are in the docs, not in the file.
22. **The server makes its own secret key** and keeps it next to the database. One thing less to fill in, and nobody runs with an
    example value.
