package androidx.media3.common

/**
 * Desktop shim for Media3's `Player`, so the shared PlayerEngine.kt (`val player: Player?`) and PlayerViewModel.kt
 * (`val player: Player?`) compile unchanged. It is only a marker: there's no Media3 on desktop. An engine that wants
 * to hand a video-surface handle to the UI (the libmpv engine in :mpv) returns an object implementing this from
 * `PlayerEngine.player`; the UI then reads `playerViewModel.player as? <ThatType>`.
 */
interface Player
