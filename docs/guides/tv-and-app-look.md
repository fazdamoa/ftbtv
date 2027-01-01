# TV and app look

**What you get:** larger text for a TV across the room, more or fewer posters on the screen, other button sizes, and
pictures of the result without owning the device.

## What's a setting

In the apps: how subtitles look, and the picture and sound settings. The size of the interface isn't a setting. On a
phone, a tablet and Android TV the system's font size applies as well, so try that first.

The web app's look comes from the server and needs no new apps. For Android and Windows you [build your
own](../building-apps.md).

## Where the sizes are

A TV is 960 × 540 units (dp) wide and high for the app, whatever its real resolution. Everything has to fit in that,
including a margin at the edges that some TVs cut off.

| What | Where |
|---|---|
| **TV text**: titles, body, labels, badges | `TvType` in `android/feature/tv/…/tv/ui/TvTheme.kt` |
| **TV posters** in rows, landscape cards | `tvPosterWidth` (104), `tvLandscapeWidth` (176) in `FtDimens`, in `Tokens.kt` |
| TV posters in grids | `gridPosterWidth` (124) in `TvDims`, in `TvTheme.kt` |
| TV side menu, margins, side panels | `TvDims`; `tvSafeHorizontal` and `tvSafeVertical` in `FtSpacing` |
| **TV buttons** | `TvButton` in `android/feature/tv/…/tv/ui/TvComponents.kt`: the two `padding` values and `heightIn`, and the icon size. Text is `TvType.bodyStrong` |
| How much a selected card grows | `focusedScale` in `FocusCard`, in `MediaCard.kt` next to it |
| TV banner height | `HeroHeight`, `CompactHeroHeight` in `android/feature/tv/…/tv/home/TvHomeScreen.kt` |
| Phone and Windows text, colours, corners, spacing | `FtType`, `FtColors`, `FtShapes`, `FtSpacing` in `Tokens.kt` |
| Phone cards | `phonePosterWidth`, `phoneLandscapeWidth` in `FtDimens` |
| Windows cards, which follow the window's width | `desktop/app/…/desktop/components/Cards.kt` |
| Web app | the variables at the top of `server/app/static/web/app.css`: `--poster`, `--land`, `--pad`, once for phones and once for wide screens |

`Tokens.kt` is `android/core/ui/src/main/java/app/ftbtv/core/ui/theme/Tokens.kt`.

Change these values, not single screens. Then everything stays consistent.

### Larger text on the TV

Multiply `fontSize` and `lineHeight` of every style in `TvType` by the same factor, 1.15 for example, and start with
that. Text gets shorter lines and is cut off sooner, so look at the home banner, a show's page and Settings
afterwards. Don't go below 10 sp anywhere: it can't be read from a sofa.

### More or fewer posters on the TV

A smaller `tvPosterWidth` puts more in a row, a larger one makes them easier to see. A row shows about 864 ÷ (width +
12) posters. If they become much taller, make `HeroHeight` smaller, or the next row drops off the screen.

### Bigger buttons on the TV

In `TvButton`, change the padding `14.dp` and `7.dp`, and `18.dp` for the height. `compact` buttons have their own
values next to them. The player and the dialogs use the same button.

## Look at a change without a device

Every screen has a test that draws it with made-up data. You don't need a TV, a phone or an emulator, only JDK 17, the
Android SDK for Android, and about 3 GB of free memory.

```bash
cd android
./gradlew :feature:tv:recordRoborazziDebug          # → feature/tv/build/screenshots/*.png
./gradlew :feature:mobile:recordRoborazziDebug      # → feature/mobile/build/screenshots/
cd ../desktop
./gradlew :app:test                                 # → app/build/screenshots/
```

For one picture: `./gradlew :feature:tv:recordRoborazziDebug --tests '*TvScreenshotTest.home_heroFocused'`. The names
are in `TvScreenshotTest.kt` and `MobileScreenshotTest.kt`.

Copy the folder before you change something, then compare. The pictures aren't kept in git. The first run downloads
libraries and some artwork and can take long; without internet the artwork is replaced by plain boxes.

The TV pictures that show problems soonest: `tv_02_home_hero_focused`, `tv_02b_home_hero_episode_overflow`,
`tv_03b_home_card_details`, `tv_13_show_detail_episodes`, `tv_15_player_overlay`, `tv_21_settings`.

For the web app, use the [development server](../customising.md#changing-code) and the browser's tools to imitate a
phone or tablet.

## Check it

- `./gradlew testDebugUnitTest` in `android/`. `TvFocusTest` and `TvServerScreenTest` check that everything can still
  be reached with the remote.
- `./gradlew test` in `desktop/` after any change in `Tokens.kt`, because the Windows app uses that file too.
- On a real TV, go through every screen with the remote only. The selected element must always be visible.

## Keep it when you update

Work on [your own fork](../customising.md#keeping-your-changes-when-you-update). If you only changed values in
`Tokens.kt` and `TvTheme.kt`, conflicts are small. Raise `versionCode` for each build you install.

## Prompt for a coding agent

> Read AGENTS.md, android/README.md and docs/guides/tv-and-app-look.md. On the TV, I want CHANGE, for example text 15
> % larger and one poster fewer in each row. Change the shared values, not single screens. Make the TV screenshots
> before and after (one Gradle build at a time, stop the daemon afterwards), look at them yourself for cut-off or
> overlapping text, and show me the home screen, a show's page and Settings side by side. Run the Android tests, and
> the desktop tests if you changed Tokens.kt.
