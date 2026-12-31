package app.ftbtv.core.data.fake

import app.ftbtv.core.model.Genre
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Person

/*
 * Sample catalog for demo mode. Image paths are real TMDB paths (verified against image.tmdb.org on 2026-12-27).
 * Logos aren't included (UIs must fall back to the title text, which they need to do for real data anyway).
 */

internal const val TMDB_IMG = "https://image.tmdb.org/t/p"
internal fun posterUrl(path: String?) = path?.let { "$TMDB_IMG/w500/$it.jpg" }
internal fun backdropUrl(path: String?) = path?.let { "$TMDB_IMG/w1280/$it.jpg" }
internal fun stillUrl(path: String?) = path?.let { "$TMDB_IMG/w300/$it.jpg" }

internal data class FakeTitle(
    val id: String,
    val kind: ItemKind,
    val title: String,
    val year: Int,
    val rating: Double,
    val overview: String,
    val poster: String?,
    val backdrop: String?,
    val genreIds: List<Int>,
    val runtimeMin: Int,
    val contentRating: String,
    val tagline: String? = null,
    /** Episode counts per season (shows only), season 1 first. */
    val seasons: List<Int> = emptyList(),
    val status: String? = null,
    val cast: List<Person> = emptyList(),
    val trailer: String? = null,
    /** Real episode titles keyed by "season:episode"; others are generated. */
    val episodeTitles: Map<String, String> = emptyMap(),
    val popularity: Int = 0,
    val trending: Int = 0,
)

internal object FakeData {
    val movieGenres = listOf(
        Genre(28, "Action"), Genre(12, "Adventure"), Genre(16, "Animation"), Genre(35, "Comedy"), Genre(80, "Crime"),
        Genre(18, "Drama"), Genre(14, "Fantasy"), Genre(878, "Science Fiction"), Genre(53, "Thriller"), Genre(10749, "Romance"),
    )
    val showGenres = listOf(
        Genre(10759, "Action & Adventure"), Genre(16, "Animation"), Genre(35, "Comedy"), Genre(80, "Crime"),
        Genre(18, "Drama"), Genre(10765, "Sci-Fi & Fantasy"), Genre(9648, "Mystery"),
    )

    private fun p(name: String, character: String) = Person(name, character, null, personId(name))

    fun personId(name: String) = "p" + (name.hashCode().toLong() and 0x7fffffff)

    val titles: List<FakeTitle> = listOf(
        FakeTitle("m603", ItemKind.Movie, "The Matrix", 1999, 8.2,
            "Set in the 22nd century, The Matrix tells the story of a computer hacker who joins a group of underground insurgents fighting the vast and powerful computers who now rule the earth.",
            "f89U3ADr1oiB1s9GkdPOEpXUk5H", "fNG7i7RqMErkcqhohV2a6cV1Ehy", listOf(28, 878), 136, "R", "Welcome to the Real World.",
            cast = listOf(p("Keanu Reeves", "Neo"), p("Laurence Fishburne", "Morpheus"), p("Carrie-Anne Moss", "Trinity"), p("Hugo Weaving", "Agent Smith")),
            trailer = "vKQi3bBA1y8", popularity = 70, trending = 40),
        FakeTitle("m27205", ItemKind.Movie, "Inception", 2010, 8.4,
            "Cobb, a skilled thief who commits corporate espionage by infiltrating the subconscious of his targets, is offered a chance to regain his old life as payment for a task considered to be impossible.",
            "9gk7adHYeDvHkCSEqAvQNLV5Uge", "8ZTVqvKDQ8emSGUEMjsS4yHAwrp", listOf(28, 878, 12), 148, "PG-13", "Your mind is the scene of the crime.",
            cast = listOf(p("Leonardo DiCaprio", "Cobb"), p("Joseph Gordon-Levitt", "Arthur"), p("Elliot Page", "Ariadne"), p("Tom Hardy", "Eames")),
            popularity = 80, trending = 30),
        FakeTitle("m157336", ItemKind.Movie, "Interstellar", 2014, 8.4,
            "The adventures of a group of explorers who make use of a newly discovered wormhole to surpass the limitations on human space travel and conquer the vast distances involved in an interstellar voyage.",
            "gEU2QniE6E77NI6lCU6MxlNBvIx", "xJHokMbljvjADYdit5fK5VQsXEG", listOf(12, 18, 878), 169, "PG-13", "Mankind was born on Earth. It was never meant to die here.",
            cast = listOf(p("Matthew McConaughey", "Cooper"), p("Anne Hathaway", "Brand"), p("Jessica Chastain", "Murph")),
            popularity = 90, trending = 55),
        FakeTitle("m693134", ItemKind.Movie, "Dune: Part Two", 2024, 8.1,
            "Follow the mythic journey of Paul Atreides as he unites with Chani and the Fremen while on a path of revenge against the conspirators who destroyed his family.",
            "1pdfLvkbY9ohJlCjQH2CZjjYVvJ", "xOMo8BRK7PfcJv9JCnx7s5hj0PX", listOf(878, 12), 167, "PG-13", "Long live the fighters.",
            cast = listOf(p("Timothée Chalamet", "Paul Atreides"), p("Zendaya", "Chani"), p("Rebecca Ferguson", "Lady Jessica"), p("Javier Bardem", "Stilgar"), p("Austin Butler", "Feyd-Rautha")),
            popularity = 99, trending = 95),
        FakeTitle("m872585", ItemKind.Movie, "Oppenheimer", 2023, 8.1,
            "The story of J. Robert Oppenheimer's role in the development of the atomic bomb during World War II.",
            "8Gxv8gSFCU0XGDykEGv7zR1n2ua", "fm6KqXpk3M2HVveHwCrBSSBaO0V", listOf(18), 181, "R", "The world forever changes.",
            cast = listOf(p("Cillian Murphy", "J. Robert Oppenheimer"), p("Emily Blunt", "Kitty Oppenheimer"), p("Robert Downey Jr.", "Lewis Strauss")),
            popularity = 85, trending = 70),
        FakeTitle("m155", ItemKind.Movie, "The Dark Knight", 2008, 8.5,
            "Batman raises the stakes in his war on crime. With the help of Lt. Jim Gordon and District Attorney Harvey Dent, Batman sets out to dismantle the remaining criminal organizations that plague the streets.",
            "qJ2tW6WMUDux911r6m7haRef0WH", "nMKdUUepR0i5zn0y1T4CsSB5chy", listOf(18, 28, 80, 53), 152, "PG-13", "Why So Serious?",
            cast = listOf(p("Christian Bale", "Bruce Wayne"), p("Heath Ledger", "Joker"), p("Aaron Eckhart", "Harvey Dent")),
            popularity = 88, trending = 20),
        FakeTitle("m550", ItemKind.Movie, "Fight Club", 1999, 8.4,
            "A ticking-time-bomb insomniac and a slippery soap salesman channel primal male aggression into a shocking new form of therapy.",
            "pB8BM7pdSp6B6Ih7QZ4DrQ3PmJK", "hZkgoQYus5vegHoetLkCJzb17zJ", listOf(18), 139, "R", "Mischief. Mayhem. Soap.",
            popularity = 60, trending = 10),
        FakeTitle("m278", ItemKind.Movie, "The Shawshank Redemption", 1994, 8.7,
            "Imprisoned in the 1940s for the double murder of his wife and her lover, upstanding banker Andy Dufresne begins a new life at the Shawshank prison.",
            "q6y0Go1tsGEsmtFryDOJo3dEmqu", "kXfqcdQKsToO0OUXHcrrNCHDBzO", listOf(18, 80), 142, "R", "Fear can hold you prisoner. Hope can set you free.",
            popularity = 75, trending = 15),
        FakeTitle("m680", ItemKind.Movie, "Pulp Fiction", 1994, 8.5,
            "A burger-loving hit man, his philosophical partner, a drug-addled gangster's moll and a washed-up boxer converge in this sprawling, comedic crime caper.",
            "d5iIlFn5s0ImszYzBPb8JPIfbXD", "suaEOtk1N1sgg2MTM7oZd2cfVp3", listOf(53, 80), 154, "R",
            "Just because you are a character doesn't mean you have character.", popularity = 65, trending = 12),
        FakeTitle("m129", ItemKind.Movie, "Spirited Away", 2001, 8.5,
            "A young girl, Chihiro, becomes trapped in a strange new world of spirits. When her parents undergo a mysterious transformation, she must call upon the courage she never knew she had to free her family.",
            "39wmItIWsg5sZMyRUHLkWBcuVCM", "Ab8mkHmkYADjU7wQiOkia9BzGvS", listOf(16, 14), 125, "PG",
            popularity = 70, trending = 25),
        FakeTitle("m238", ItemKind.Movie, "The Godfather", 1972, 8.7,
            "Spanning the years 1945 to 1955, a chronicle of the fictional Italian-American Corleone crime family.",
            "3bhkrj58Vtu7enYsRolD1fZdja1", "tmU7GeKVybMWFButWEGl2M4GeiP", listOf(18, 80), 175, "R", "An offer you can't refuse.",
            popularity = 72, trending = 8),
        FakeTitle("m335984", ItemKind.Movie, "Blade Runner 2049", 2017, 7.6,
            "Thirty years after the events of the first film, a new blade runner, LAPD Officer K, unearths a long-buried secret that has the potential to plunge what's left of society into chaos.",
            "gajva2L0rPYkEWjzgFlBXCAVBE5", "ilRyazdMJwN05exqhwK4tMKBYZs", listOf(878, 18), 164, "R",
            "The key to the future is finally unearthed.", popularity = 68, trending = 35),
        FakeTitle("m545611", ItemKind.Movie, "Everything Everywhere All at Once", 2022, 7.8,
            "An aging Chinese immigrant is swept up in an insane adventure, where she alone can save what's important to her by connecting with the lives she could have led in other universes.",
            "w3LxiVYdWWRvEVdn5RYq6jIqkb1", null, listOf(28, 12, 878, 35), 140, "R",
            popularity = 62, trending = 22),
        FakeTitle("m496243", ItemKind.Movie, "Parasite", 2019, 8.5,
            "All unemployed, Ki-taek's family takes peculiar interest in the wealthy and glamorous Parks for their livelihood until they get entangled in an unexpected incident.",
            "7IiTTgloJzvGI1TAYymCfbfl3vT", "TU9NIjwzjoKPwQHoHshkFcQUCG", listOf(35, 53, 18), 133, "R", "Act like you own the place.",
            popularity = 66, trending = 18),
        FakeTitle("m414906", ItemKind.Movie, "The Batman", 2022, 7.7,
            "In his second year of fighting crime, Batman uncovers corruption in Gotham City that connects to his own family while facing a serial killer known as the Riddler.",
            null, "5P8SmMzSNYikXpxil6BYzJ16611", listOf(80, 53, 28), 177, "PG-13", "Unmask the truth.",
            popularity = 78, trending = 45),
        FakeTitle("m299534", ItemKind.Movie, "Avengers: Endgame", 2019, 8.2,
            "After the devastating events of Avengers: Infinity War, the universe is in ruins. With the help of remaining allies, the Avengers assemble once more.",
            null, "7RyHsO4yDXtBv1zUU3mTpHeQ0d5", listOf(12, 878, 28), 181, "PG-13", "Avenge the fallen.",
            popularity = 82, trending = 28),
        FakeTitle("m10020", ItemKind.Movie, "Beauty and the Beast", 1991, 7.7,
            "Follow the adventures of Belle, a bright young woman who finds herself in the castle of a prince who's been turned into a mysterious beast.",
            "hUJ0UvQ5tgE2Z9WpfuduVSdiCiU", null, listOf(10749, 16, 14), 84, "G", "The most beautiful love story ever told.",
            popularity = 50, trending = 5),
        // The demo's "rotten" ratings example (low popularity so it sorts last and doesn't crowd the rows).
        FakeTitle("m526896", ItemKind.Movie, "Morbius", 2022, 6.3,
            "Dangerously ill with a rare blood disorder, and determined to save others suffering his same fate, Dr. Michael Morbius attempts a desperate gamble.",
            "Av8Z2jZhEm1FLkFzMThzz9hndJF", "jzWT0zd8U77fqWg5WgUfYaMzSFz", listOf(28, 878, 14), 104, "PG-13", "A new Marvel legend arrives.",
            cast = listOf(p("Jared Leto", "Dr. Michael Morbius"), p("Matt Smith", "Milo"), p("Adria Arjona", "Martine Bancroft")),
            popularity = 12, trending = 1),

        // ---- Shows ----
        FakeTitle("s1399", ItemKind.Show, "Game of Thrones", 2011, 8.5,
            "Seven noble families fight for control of the mythical land of Westeros. Friction between the houses leads to full-scale war.",
            "1XS1oqL89opfnbLl8WnZY1O1uJx", "suopoADq0k8YZr4dQXcU6pToj6s", listOf(10765, 18, 10759), 60, "TV-MA", "Winter is coming.",
            seasons = listOf(10, 10, 10, 10, 10, 10, 7, 6), status = "Ended",
            cast = listOf(p("Emilia Clarke", "Daenerys Targaryen"), p("Kit Harington", "Jon Snow"), p("Peter Dinklage", "Tyrion Lannister"), p("Lena Headey", "Cersei Lannister")),
            episodeTitles = mapOf(
                "1:1" to "Winter Is Coming", "1:2" to "The Kingsroad", "1:3" to "Lord Snow",
                "1:4" to "Cripples, Bastards, and Broken Things", "1:5" to "The Wolf and the Lion", "1:6" to "A Golden Crown",
                "1:7" to "You Win or You Die", "1:8" to "The Pointy End", "1:9" to "Baelor", "1:10" to "Fire and Blood",
            ), popularity = 95, trending = 60),
        FakeTitle("s1396", ItemKind.Show, "Breaking Bad", 2008, 8.9,
            "Walter White, a New Mexico chemistry teacher, is diagnosed with Stage III cancer and given a prognosis of only two years left to live. He becomes filled with a sense of fearlessness and an unrelenting desire to secure his family's financial future.",
            "ggFHVNu6YYI5L9pCfOacjizRGt", "tsRy63Mu5cu8etL1X7ZLyf7UP1M", listOf(18, 80), 47, "TV-MA", "Remember my name.",
            seasons = listOf(7, 13, 13, 13, 16), status = "Ended",
            cast = listOf(p("Bryan Cranston", "Walter White"), p("Aaron Paul", "Jesse Pinkman"), p("Anna Gunn", "Skyler White"), p("Bob Odenkirk", "Saul Goodman")),
            episodeTitles = mapOf(
                "1:1" to "Pilot", "1:2" to "Cat's in the Bag...", "1:3" to "...And the Bag's in the River", "1:4" to "Cancer Man",
                "1:5" to "Gray Matter", "1:6" to "Crazy Handful of Nothin'", "1:7" to "A No-Rough-Stuff-Type Deal",
            ), popularity = 92, trending = 40),
        FakeTitle("s66732", ItemKind.Show, "Stranger Things", 2016, 8.6,
            "When a young boy vanishes, a small town uncovers a mystery involving secret experiments, terrifying supernatural forces, and one strange little girl.",
            "49WJfeN0moxb9IPfGn8AIqMGskD", "56v2KjBlU4XaOv9rVYEQypROD7P", listOf(10765, 9648, 18), 55, "TV-14",
            seasons = listOf(8, 9, 8, 9, 8), status = "Ended", popularity = 90, trending = 85),
        FakeTitle("s95396", ItemKind.Show, "Severance", 2022, 8.4,
            "Mark leads a team of office workers whose memories have been surgically divided between their work and personal lives.",
            "lFf6LLrQjYldcZItzOkGmMMigP7", null, listOf(18, 9648, 10765), 50, "TV-MA",
            seasons = listOf(9, 10, 4), status = "Returning Series", popularity = 80, trending = 75),
        FakeTitle("s100088", ItemKind.Show, "The Last of Us", 2023, 8.6,
            "Twenty years after modern civilization has been destroyed, Joel, a hardened survivor, is hired to smuggle Ellie, a 14-year-old girl, out of an oppressive quarantine zone.",
            "uKvVjHNqB5VmOrdxqAt2F7J78ED", "uDgy6hyPd82kOHh6I95FLtLnj6p", listOf(18), 55, "TV-MA",
            seasons = listOf(9, 7), status = "Returning Series",
            cast = listOf(p("Pedro Pascal", "Joel Miller"), p("Bella Ramsey", "Ellie Williams")), popularity = 86, trending = 80),
        FakeTitle("s94997", ItemKind.Show, "House of the Dragon", 2022, 8.4,
            "The Targaryen dynasty is at the absolute apex of its power, with more than 15 dragons under their yoke. Most empires crumble from such heights.",
            "z2yahl2uefxDCl0nogcRBstwruJ", null, listOf(10765, 18, 10759), 60, "TV-MA",
            seasons = listOf(10, 8), status = "Returning Series", popularity = 84, trending = 50),
        FakeTitle("s82856", ItemKind.Show, "The Mandalorian", 2019, 8.5,
            "After the fall of the Galactic Empire, lawlessness has spread throughout the galaxy. A lone gunfighter makes his way through the outer reaches, earning his keep as a bounty hunter.",
            "eU1i6eHXlzMOlEq0ku1Rzq7Y4wA", "9ijMGlJKqcslswWUzTEwScm82Gs", listOf(10765, 10759, 18), 40, "TV-14", "Bounty hunting is a complicated profession.",
            seasons = listOf(8, 8, 8), status = "Returning Series",
            episodeTitles = mapOf(
                "1:1" to "Chapter 1: The Mandalorian", "1:2" to "Chapter 2: The Child", "1:3" to "Chapter 3: The Sin",
                "1:4" to "Chapter 4: Sanctuary", "1:5" to "Chapter 5: The Gunslinger", "1:6" to "Chapter 6: The Prisoner",
                "1:7" to "Chapter 7: The Reckoning", "1:8" to "Chapter 8: Redemption",
            ), popularity = 83, trending = 45),
        FakeTitle("s94605", ItemKind.Show, "Arcane", 2021, 8.7,
            "Amid the stark discord of twin cities Piltover and Zaun, two sisters fight on rival sides of a war between magic technologies and clashing convictions.",
            "fqldf2t8ztc9aiwn3k6mlX3tvRT", null, listOf(16, 10765, 10759), 40, "TV-14",
            seasons = listOf(9, 9), status = "Ended", popularity = 79, trending = 30),
        FakeTitle("s136315", ItemKind.Show, "The Bear", 2022, 8.2,
            "Carmy, a young fine-dining chef, comes home to Chicago to run his late brother's Italian beef sandwich shop.",
            "sHFlbKS3WLqMnp9t2ghADIJFnuQ", null, listOf(35, 18), 30, "TV-MA",
            seasons = listOf(8, 10, 10, 10), status = "Returning Series", popularity = 70, trending = 38),
        FakeTitle("s126308", ItemKind.Show, "Shōgun", 2024, 8.5,
            "In Japan in the year 1600, Lord Yoshii Toranaga is fighting for his life as his enemies on the Council of Regents unite against him.",
            "7O4iVfOMQmdCSxhOg1WnzG1AgYT", null, listOf(18, 10759), 60, "TV-MA",
            seasons = listOf(10), status = "Returning Series", popularity = 77, trending = 42),
        FakeTitle("s76331", ItemKind.Show, "Succession", 2018, 8.3,
            "Follow the lives of the Roy family as they contemplate their future once their aging father begins to step back from the media and entertainment conglomerate they control.",
            "7HW47XbkNQ5fiwQFYGWdw9gs144", null, listOf(18), 60, "TV-MA",
            seasons = listOf(10, 10, 9, 10), status = "Ended", popularity = 69, trending = 14),
        FakeTitle("s60059", ItemKind.Show, "Better Call Saul", 2015, 8.7,
            "Six years before Saul Goodman meets Walter White. We meet him when the man who will become Saul Goodman is known as Jimmy McGill.",
            "fC2HDm5t0kHl7mTm7jxMR31b7by", null, listOf(80, 18), 46, "TV-MA",
            seasons = listOf(10, 10, 10, 10, 10, 13), status = "Ended", popularity = 74, trending = 16),
        FakeTitle("s76479", ItemKind.Show, "The Boys", 2019, 8.5,
            "A group of vigilantes known informally as \"The Boys\" set out to take down corrupt superheroes with no more than blue-collar grit and a willingness to fight dirty.",
            "2zmTngn1tYC1AvfnrFLhxeD82hz", null, listOf(10765, 10759, 35), 60, "TV-MA",
            seasons = listOf(8, 8, 8, 8), status = "Returning Series", popularity = 81, trending = 58),
    )

    val byId: Map<String, FakeTitle> = titles.associateBy { it.id }

    /**
     * Open films by the Blender Foundation (CC BY 3.0, blender.org), hosted by the Internet Archive, so demo mode plays
     * something real. Duration in ms.
     */
    val sampleStreams = listOf(
        "https://archive.org/download/BigBuckBunny_124/Content/big_buck_bunny_720p_surround.mp4" to 596_000L,
        "https://archive.org/download/ElephantsDream/ed_hd_512kb.mp4" to 653_000L,
        "https://archive.org/download/Sintel/sintel-2048-stereo_512kb.mp4" to 888_000L,
    )

    /** Always 404s: used to demo the source_gone → retry-with-exclude path (first source of [GONE_FIRST_SOURCE_ITEM]). */
    const val BROKEN_STREAM = "https://download.blender.org/demo/movies/ftbtv-gone.mp4"
    const val GONE_FIRST_SOURCE_ITEM = "m680"

    /** Not in library and nothing cached: `POST /v1/play` → 404 no_source, so the "Request" flow can be demoed. */
    const val NO_SOURCE_ITEM = "m545611"

    /** Items whose first play goes through the 202 → poll jobs → ready path (anything not in the library does). */
    val initialLibrary = setOf("m603", "m27205", "m693134", "m872585", "m155", "m278", "m550", "m680", "s1399", "s1396", "s66732", "s82856")
}
