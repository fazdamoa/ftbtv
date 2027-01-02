package app.ftbtv.core.model

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decodes every contract shape in docs/api.md from fixtures in src/test/resources/fixtures. */
class DtoDecodingTest {

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader!!.getResource("fixtures/$name")) { "missing fixture $name" }.readText()

    private inline fun <reified T> decode(name: String): T = FtJson.decodeFromString<T>(fixture(name))

    @Test fun card_full_ignoresUnknownKeys() {
        val c = decode<Card>("card_movie.json")
        assertEquals("m603", c.id)
        assertEquals(ItemKind.Movie, c.kind)
        assertEquals(1999, c.year)
        assertEquals(8.2, c.rating!!, 0.001)
        assertEquals(1_234_000L, c.progress!!.positionMs)
        assertEquals(15.1f, c.progress!!.percent, 0.001f)
        assertNull(c.images.logo)
        assertTrue(c.inLibrary)
    }

    @Test fun card_minimal_defaults() {
        val c = decode<Card>("card_episode_minimal.json")
        assertEquals(ItemKind.Episode, c.kind)
        assertNull(c.subtitle); assertNull(c.year); assertNull(c.progress); assertNull(c.images.poster)
    }

    @Test fun card_unknownKind_coercesToUnknown() {
        assertEquals(ItemKind.Unknown, decode<Card>("card_unknown_kind.json").kind)
    }

    @Test fun itemDetail_show() {
        val d = decode<ItemDetail>("item_show.json")
        assertEquals(ItemKind.Show, d.kind)
        assertEquals(2, d.seasons!!.size)
        assertEquals(0, d.seasons!!.last().number)
        assertEquals("s1399:1:4", d.nextUp!!.id)
        assertEquals(true, d.followed)
        assertNull(d.cast[1].character)
        assertEquals("KPLWWIOCOOQ", d.trailerYoutubeKey)
        assertEquals(d.id, d.toCard().id)
    }

    @Test fun itemDetail_episode_and_minimalMovie() {
        val e = decode<ItemDetail>("item_episode.json")
        assertEquals("s1399", e.showId); assertEquals(1, e.seasonNumber); assertEquals(3, e.episodeNumber)
        assertNull(e.seasons)
        val m = decode<ItemDetail>("item_movie_minimal.json")
        assertTrue(m.genres.isEmpty()); assertNull(m.nextUp); assertNull(m.followed)
    }

    @Test fun home_rows_and_unknownStyle() {
        val h = decode<HomeResponse>("home.json")
        assertEquals(1, h.hero.size)
        assertEquals(RowIds.CONTINUE, h.rows[0].id)
        assertEquals(RowStyle.Landscape, h.rows[0].style)
        assertEquals("/v1/browse/movie?sort=trending", h.rows[1].browse)
        assertEquals(RowStyle.Poster, h.rows[2].style) // "carousel" coerced to default
    }

    @Test fun paged_genres_season() {
        val p = FtJson.decodeFromString(Paged.serializer(Card.serializer()), fixture("paged_cards.json"))
        assertEquals(7, p.totalPages); assertTrue(p.hasMore); assertEquals(ItemKind.Show, p.items[1].kind)
        val g = decode<GenresResponse>("genres.json")
        assertEquals(878, g.movie[1].id)
        val s = decode<SeasonResponse>("season.json")
        assertEquals("Trouble is brewing...", s.season.overview)
        assertTrue(s.episodes[0].progress!!.watched)
        assertFalse(s.episodes[1].aired)
    }

    @Test fun deviceProfile_roundTrip() {
        val d = decode<DeviceProfile>("device_profile.json")
        assertEquals(FormFactor.Tv, d.formFactor)
        assertEquals(Quality.Best, d.quality)
        assertEquals(listOf(5, 8), d.dolbyVisionProfiles)
        val json = FtJson.encodeToString(DeviceProfile.serializer(), d)
        assertEquals(d, FtJson.decodeFromString(DeviceProfile.serializer(), json))
        assertTrue(json.contains("\"formFactor\":\"tv\""))
        assertTrue(FtJson.encodeToString(DeviceProfile.serializer(), d.copy(quality = Quality.DataSaver)).contains("\"dataSaver\""))
    }

    @Test fun sources_and_playback() {
        val s = decode<SourceInfo>("source_info.json")
        assertEquals(78_123_456_789L, s.sizeBytes)
        assertEquals(Resolution.P2160, s.resolution)
        val list = decode<SourcesResponse>("sources.json").sources
        assertEquals("4320p", list[1].resolution) // unknown values preserved, not crashing
        assertFalse(list[1].playable)
        val pb = decode<Playback>("playback.json")
        assertEquals(MimeTypes.MKV, pb.mimeType)
        assertEquals(600_000L, pb.resumePositionMs)
        assertEquals("s1399:1:4", pb.next!!.id)
        val pending = decode<PlayPending>("play_pending.json")
        assertEquals(JobStatus.Searching, pending.job.status)
        assertEquals(2000L, pending.pollAfterMs)
    }

    @Test fun jobs() {
        val j = decode<Job>("job.json")
        assertEquals(JobKind.Request, j.kind); assertEquals(0.42f, j.progress!!, 0.0001f)
        val list = FtJson.decodeFromString(ListSerializer(Job.serializer()), fixture("jobs.json"))
        assertEquals(JobStatus.Ready, list[0].status)
        assertEquals(JobStatus.Unknown, list[1].status)
    }

    @Test fun auth_shapes() {
        val t = decode<Tokens>("tokens.json")
        assertEquals("r3fr3sh", t.refreshToken); assertTrue(t.user.isAdmin)
        assertFalse(decode<User>("user.json").isAdmin)
        val sessions = FtJson.decodeFromString(ListSerializer(Session.serializer()), fixture("sessions.json"))
        assertEquals(DeviceKind.Tv, sessions[0].deviceKind); assertTrue(sessions[1].current)
        val ds = decode<DeviceStartResponse>("device_start.json")
        assertEquals("ABCD-1234", ds.userCode); assertEquals(5, ds.interval)
        assertEquals("INV-XYZ", decode<InviteResponse>("invite.json").code)
        assertFalse(FtJson.decodeFromString(ListSerializer(AdminUser.serializer()), fixture("admin_users.json"))[0].disabled)
    }

    @Test fun misc_shapes() {
        val p = decode<Problem>("problem.json")
        assertEquals("token_reused", p.type); assertEquals(401, p.status)
        assertTrue(decode<Health>("health.json").ok)
        val latest = decode<AppUpdateResponse>("app_update.json").latest!!
        assertEquals(7, latest.versionCode)
        assertEquals("c2ln", latest.signature)
        assertNull(decode<AppUpdateResponse>("app_update_none.json").latest)
    }

    @Test fun requestBodies_encodeCamelCase_andOmitNulls() {
        val play = FtJson.encodeToString(PlayRequest.serializer(), PlayRequest("m603", DeviceProfile(), excludeSourceIds = listOf("v_1")))
        val obj = FtJson.parseToJsonElement(play).jsonObject
        assertTrue("excludeSourceIds" in obj); assertFalse("sourceId" in obj)
        assertEquals("\"local\"", obj["purpose"].toString())
        val progress = FtJson.encodeToString(ProgressRequest.serializer(), ProgressRequest("m603", "ps", 1, 2, ProgressEvent.Tick))
        assertTrue(progress.contains("\"event\":\"tick\""))
        val login = FtJson.encodeToString(LoginRequest.serializer(), LoginRequest("u", "p", "Pixel", DeviceKind.Phone))
        assertTrue(login.contains("\"deviceKind\":\"phone\""))
    }

    @Test fun itemIds() {
        assertEquals(ItemKind.Episode, ItemIds.kindOf("s1399:1:3"))
        assertEquals(ItemKind.Show, ItemIds.kindOf("s1399"))
        assertEquals(ItemKind.Movie, ItemIds.kindOf("m603"))
        assertEquals(ItemKind.Unknown, ItemIds.kindOf("s1399:1"))
        assertEquals("s1399", ItemIds.showIdOf("s1399:1:3"))
        assertEquals(1 to 3, ItemIds.seasonEpisodeOf("s1399:1:3"))
    }

    @Test fun moodsAndAgent() {
        assertEquals(Mood("sci-fi", "Science fiction"), decode<MoodsResponse>("moods.json").moods[1])
        assertEquals("Horror", decode<MoodResponse>("mood.json").name)
        val a = decode<AgentResponse>("agent.json")
        assertEquals(AgentRequest(12, AgentRequest.REFRESH_PICKS, "failed", "Try again later."), a.requests[0])
        assertFalse(a.requests[0].unfinished || a.requests[0].done)
    }

    @Test fun lists() {
        val r = decode<ListsResponse>("lists.json")
        assertTrue(r.available); assertEquals(10, r.max)
        assertEquals(MdbList(2194, "Latest TV Shows", "sam", 300, "show", "https://mdblist.com/lists/sam/latest-tv-shows", true), r.lists[0])
        assertNull(r.lists[1].mediaType); assertNull(r.lists[1].url)
    }

    @Test fun itemDetail_ratingsAndReviews() {
        val d = decode<ItemDetail>("item_movie_ratings.json")
        assertEquals("Because you liked Dark City.", d.pickReason)
        assertNull(decode<ItemDetail>("item_show.json").pickReason)  // a server without picks
        val r = d.ratings!!
        assertEquals(83, r.tomatometer); assertEquals(TomatometerState.Fresh, r.tomatometerState)
        assertEquals(85, r.audienceScore); assertEquals(AudienceState.Upright, r.audienceState)
        assertEquals(8.7, r.imdb!!, 0.001); assertEquals(73, r.metacritic); assertEquals(8.2, r.tmdb!!, 0.001)
        assertEquals(150, r.criticCount); assertEquals(250_000, r.audienceCount)
        assertEquals(2, d.reviews.size)
        assertEquals("Brent Marchant", d.reviews[0].author)
        assertEquals(9.0, d.reviews[0].rating!!, 0.001)
        assertEquals("2024-03-01T12:00:00Z", d.reviews[0].createdAt)
        assertNull(d.reviews[1].avatar); assertNull(d.reviews[1].rating); assertNull(d.reviews[1].url)
    }

    @Test fun itemDetail_partialRatings_unknownStateIsNull_andOlderServerHasNone() {
        val r = decode<ItemDetail>("item_ratings_partial.json").ratings!!
        assertEquals(41, r.tomatometer)
        assertNull(r.tomatometerState) // "certified_fresh" isn't in the contract → null, not a crash
        assertNull(r.audienceScore); assertNull(r.imdb); assertNull(r.metacritic)
        assertEquals(6.1, r.tmdb!!, 0.001)
        val old = decode<ItemDetail>("item_movie_minimal.json")
        assertNull(old.ratings); assertTrue(old.reviews.isEmpty())
    }

    @Test fun subtitles_shapes() {
        val st = decode<SubtitleStatus>("subtitle_status.json")
        assertTrue(st.enabled); assertEquals(17, st.downloadsRemaining)
        val res = decode<SubtitleSearchResponse>("subtitle_search.json").results
        assertEquals(2, res.size)
        assertTrue(res[0].hashMatch); assertEquals(48211, res[0].downloads); assertEquals("en", res[0].language)
        assertTrue(res[1].hearingImpaired); assertNull(res[1].release)
        val f = decode<SubtitleFile>("subtitle_file.json")
        assertEquals("application/x-subrip", f.mimeType); assertEquals("en", f.language)
        assertTrue(f.url.contains("/sub/"))
        val body = FtJson.encodeToString(SubtitleSearchRequest.serializer(), SubtitleSearchRequest("m603", null, listOf("en")))
        val obj = FtJson.parseToJsonElement(body).jsonObject
        assertFalse("playSessionId" in obj); assertEquals("[\"en\"]", obj["languages"].toString())
        assertEquals("{\"subtitleId\":\"os_1\",\"itemId\":\"m603\"}", FtJson.encodeToString(SubtitleFetchRequest.serializer(), SubtitleFetchRequest("os_1", "m603")))
    }
}
