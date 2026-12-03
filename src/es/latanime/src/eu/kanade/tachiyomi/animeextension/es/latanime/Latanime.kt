package eu.kanade.tachiyomi.animeextension.es.latanime

import android.util.Base64
import androidx.preference.PreferenceScreen
import aniyomi.lib.doodextractor.DoodExtractor
import aniyomi.lib.filemoonextractor.FilemoonExtractor
import aniyomi.lib.megaextractor.MegaExtractor
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.mp4uploadextractor.Mp4uploadExtractor
import aniyomi.lib.okruextractor.OkruExtractor
import aniyomi.lib.streamwishextractor.StreamWishExtractor
import aniyomi.lib.universalextractor.UniversalExtractor
import aniyomi.lib.uqloadextractor.UqloadExtractor
import aniyomi.lib.vidguardextractor.VidGuardExtractor
import aniyomi.lib.voeextractor.VoeExtractor
import aniyomi.lib.youruploadextractor.YourUploadExtractor
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.addListPreference
import keiyoushi.utils.getPreferencesLazy
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class Latanime :
    AniSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = false

    private val preferences by getPreferencesLazy()

    private val okruExtractor by lazy { OkruExtractor(client) }
    private val mp4uploadExtractor by lazy { Mp4uploadExtractor(client) }
    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val uqloadExtractor by lazy { UqloadExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val yourUploadExtractor by lazy { YourUploadExtractor(client) }
    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val streamWishExtractor by lazy { StreamWishExtractor(client, headers) }
    private val vidGuardExtractor by lazy { VidGuardExtractor(client) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    override suspend fun getPopularAnime(page: Int): AnimesPage = client.get("$baseUrl/emision?p=$page", headers)
        .use { it.asJsoup().toAnimesPage() }

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val url = if (query.isNotBlank()) {
            "$baseUrl/buscar".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("p", page.toString())
                .build()
        } else {
            "$baseUrl/animes".toHttpUrl().newBuilder().apply {
                Filters.getQueryParameters(filters).forEach { (key, value) -> addQueryParameter(key, value) }
                addQueryParameter("p", page.toString())
            }.build()
        }
        return client.get(url, headers).use { it.asJsoup().toAnimesPage() }
    }

    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        if (!fetchDetails && !fetchEpisodes) return SAnimeUpdate(anime = anime, episodes = episodes)

        val document = client.get("$baseUrl${anime.url}", headers).use { it.asJsoup() }

        val newEpisodes = if (fetchEpisodes) parseEpisodes(document) else episodes
        return SAnimeUpdate(
            anime = if (fetchDetails) parseDetails(document, anime) else anime,
            episodes = newEpisodes,
        )
    }

    private fun parseDetails(document: Document, anime: SAnime): SAnime = SAnime.create().apply {
        url = anime.url
        title = document.selectFirst(DETAIL_TITLE_SELECTOR)!!.text()
        thumbnail_url = anime.thumbnail_url
        description = document.selectFirst(DETAIL_DESCRIPTION_SELECTOR)?.text()
            ?.takeIf { it.isNotEmpty() } ?: anime.description
        genre = document.select(DETAIL_GENRE_SELECTOR).joinToString { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.genre
        status = parseStatus(document.selectFirst(DETAIL_STATUS_SELECTOR)?.ownText().orEmpty())
            .takeIf { it != SAnime.UNKNOWN } ?: anime.status
        initialized = true
    }

    private fun parseEpisodes(document: Document): List<SEpisode> {
        val elements = document.select(EPISODE_SELECTOR)
        if (elements.isEmpty()) {
            // Pre-release entries render the details page with no episodes yet
            if (document.selectFirst(DETAIL_TITLE_SELECTOR) != null) return emptyList()
            throw Exception("Could not find the episode list. Check if there are any in WebView.")
        }
        return elements.mapNotNull { element ->
            val path = element.absUrl("href").toHttpUrlOrNull()?.encodedPath ?: return@mapNotNull null
            val name = element.text().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val number = EPISODE_TITLE_REGEX.find(name)?.groupValues?.get(1)
                ?: EPISODE_URL_REGEX.find(path)?.groupValues?.get(1)
            val episodeNumber = number?.toFloatOrNull() ?: return@mapNotNull null
            SEpisode.create().apply {
                setUrlWithoutDomain(path)
                this.name = name
                episode_number = episodeNumber
            }
        }.distinctBy { it.url }.sortedByDescending { it.episode_number }
    }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val document = client.get("$baseUrl${episode.url}", headers).use { it.asJsoup() }
        return document.select(SERVER_SELECTOR).mapNotNull { element ->
            val encoded = element.attr("data-player").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val url = embedUrl(encoded) ?: return@mapNotNull null
            Hoster(hosterUrl = url, hosterName = url.toHttpUrl().host.removePrefix("www."))
        }.distinctBy { it.hosterUrl }
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        val prefix = "${hoster.hosterName} - "
        // The site's server labels are stale, so dispatch on the embed url alone
        return when (serverFamily(url)) {
            "voe" -> voeExtractor.videosFromUrl(url, prefix)
            "okru" -> okruExtractor.videosFromUrl(url, prefix)
            "filemoon" -> filemoonExtractor.videosFromUrl(url, prefix = prefix)
            "mp4upload" -> mp4uploadExtractor.videosFromUrl(url, headers, prefix = prefix)
            "uqload" -> uqloadExtractor.videosFromUrl(url, prefix)
            "doodstream" -> doodExtractor.videosFromUrl(url, prefix)
            "yourupload" -> yourUploadExtractor.videoFromUrl(url, headers = headers, prefix = prefix)
            "streamwish" -> streamWishExtractor.videosFromUrl(url, videoNameGen = { "$prefix$it" })
            "vidguard" -> vidGuardExtractor.videosFromUrl(url, prefix = prefix)
            "mixdrop" -> mixDropExtractor.videosFromUrl(url, prefix = prefix)
            "mega" -> megaExtractor.videosFromUrl(url, prefix)
            // UniversalExtractor labels the video with the host itself
            else -> universalExtractor.videosFromUrl(url, headers)
        }.distinctBy { it.videoUrl }
    }

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(PREF_QUALITY_KEY, PREF_QUALITY_DEFAULT)!!
        return sortedWith(
            compareBy<Video>(
                { it.videoTitle.contains(quality) },
                { RESOLUTION_REGEX.find(it.videoTitle)?.groupValues?.get(1)?.toIntOrNull() ?: 0 },
            ),
        ).reversed()
    }

    override fun getFilterList(): AnimeFilterList = Filters.FILTER_LIST

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        screen.addListPreference(
            key = PREF_QUALITY_KEY,
            title = "Preferred quality",
            entries = PREF_QUALITY_ENTRIES,
            entryValues = PREF_QUALITY_VALUES,
            default = PREF_QUALITY_DEFAULT,
            summary = "%s",
        )
    }

    private fun Document.toAnimesPage(): AnimesPage = AnimesPage(
        select(ANIME_SELECTOR).map(::animeFromElement),
        selectFirst(NEXT_PAGE_SELECTOR) != null,
    )

    private fun animeFromElement(element: Element): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(element.selectFirst(ANIME_LINK_SELECTOR)!!.absUrl("href"))
        title = element.selectFirst(ANIME_TITLE_SELECTOR)!!.text()
        // lozad keeps the real cover in data-src and a placeholder in src
        thumbnail_url = element.selectFirst("img")?.let { img ->
            img.absUrl("data-src").takeIf { it.isNotEmpty() } ?: img.absUrl("src")
        }?.takeIf { it.isNotEmpty() && !it.endsWith(PLACEHOLDER_IMAGE) }
    }

    private fun parseStatus(value: String): Int {
        val status = value.lowercase()
        return when {
            "emis" in status -> SAnime.ONGOING
            "finaliz" in status -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
    }

    private fun serverFamily(url: String): String? {
        val host = url.toHttpUrl().host.lowercase()
        return SERVER_FAMILIES.firstOrNull { (_, tokens) -> tokens.any { it in host } }?.first
    }

    // data-player holds a base64 url, occasionally a full iframe tag
    private fun embedUrl(encoded: String): String? {
        val decoded = runCatching {
            String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return null
        val value = if (decoded.contains("<iframe", ignoreCase = true)) {
            Jsoup.parseBodyFragment(decoded, baseUrl).selectFirst("iframe")?.absUrl("src")
        } else {
            decoded.trim()
        }?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = if (value.startsWith("//")) "https:$value" else value
        val httpUrl = normalized.toHttpUrlOrNull() ?: return null
        return normalized.takeIf { httpUrl.scheme == "https" || httpUrl.scheme == "http" }
    }

    companion object {
        private const val ANIME_SELECTOR = "div.row > div:has(a[href*=/anime/])"
        private const val ANIME_LINK_SELECTOR = "a[href*=/anime/]"
        private const val ANIME_TITLE_SELECTOR = "div.seriedetails > h2, div.seriedetails > h3"
        private const val NEXT_PAGE_SELECTOR = "ul.pagination > li.active ~ li:has(a)"
        private const val PLACEHOLDER_IMAGE = "/img/anime.png"
        private const val DETAIL_TITLE_SELECTOR = "div.row > div > h2"
        private const val DETAIL_GENRE_SELECTOR = "a[href*=/genero/]"
        private const val DETAIL_DESCRIPTION_SELECTOR = "div.row > div > p.my-2"
        private const val DETAIL_STATUS_SELECTOR = "button.btn-estado"
        private const val EPISODE_SELECTOR = "a[href*=/ver/]"
        private const val SERVER_SELECTOR = "li#play-video > a.play-video"

        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080"
        private val PREF_QUALITY_ENTRIES = listOf("1080p", "720p", "480p", "360p", "240p")
        private val PREF_QUALITY_VALUES = listOf("1080", "720", "480", "360", "240")

        private val EPISODE_TITLE_REGEX = Regex("""Cap[ií]tulo\s+(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        private val EPISODE_URL_REGEX = Regex("""-episodio-(\d+(?:\.\d+)?)""")
        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")

        private val SERVER_FAMILIES = listOf(
            "voe" to listOf(
                "voe", "tubelessceliolymph", "simpulumlamerop", "urochsunloath",
                "nathanfromsubject", "yip.", "metagnathtuggers", "donaldlineelse",
            ),
            "okru" to listOf("ok.ru", "okru"),
            "filemoon" to listOf("filemoon", "moonplayer", "moviesm4u", "files.im", "byse"),
            "mp4upload" to listOf("mp4upload"),
            "uqload" to listOf("uqload"),
            "doodstream" to listOf(
                "doodstream", "dood.", "ds2play", "dsvplay", "doods.", "ds2video",
                "dooood", "d000d", "d0000d", "playmogo", "myvidplay", "vidply", "doply",
            ),
            "yourupload" to listOf("yourupload"),
            "streamwish" to listOf(
                "wishembed", "streamwish", "strwish", "wish", "kswplayer", "swhoi",
                "multimovies", "neko-stream", "swdyu", "iplayerhls", "streamgg",
            ),
            "vidguard" to listOf("vembed", "guard", "listeamed", "bembed", "vgfplay"),
            "mixdrop" to listOf("mixdrop", "mxdrop"),
            "mega" to listOf("mega.nz", "mega.co.nz"),
        )
    }
}
