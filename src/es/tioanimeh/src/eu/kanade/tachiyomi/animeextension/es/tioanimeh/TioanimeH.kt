package eu.kanade.tachiyomi.animeextension.es.tioanimeh

import androidx.preference.PreferenceScreen
import aniyomi.lib.megaextractor.MegaExtractor
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.okruextractor.OkruExtractor
import aniyomi.lib.universalextractor.UniversalExtractor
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
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class TioanimeH :
    AniSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val preferences by getPreferencesLazy()

    private val origen: TioAnimeHFilters.TioAnimeHFiltersData.ORIGEN
        get() = when (name) {
            "TioAnime" -> TioAnimeHFilters.TioAnimeHFiltersData.ORIGEN.ANIME
            else -> TioAnimeHFilters.TioAnimeHFiltersData.ORIGEN.HENTAI
        }

    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val vidGuardExtractor by lazy { VidGuardExtractor(client) }
    private val okruExtractor by lazy { OkruExtractor(client) }
    private val yourUploadExtractor by lazy { YourUploadExtractor(client) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    override suspend fun getPopularAnime(page: Int): AnimesPage =
        client.get("$baseUrl/directorio?p=$page", headers).use { it.asJsoup().toAnimesPage() }

    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        if (page > 1) return AnimesPage(emptyList(), false)
        return client.get(baseUrl, headers).use { it.asJsoup().toLatestPage() }
    }

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val params = TioAnimeHFilters.getSearchParameters(filters, origen)
        val url = when {
            query.isNotBlank() -> "$baseUrl/directorio?q=$query&p=$page"
            params.filter.isNotBlank() -> "$baseUrl/directorio${params.getQuery()}&p=$page"
            else -> "$baseUrl/directorio?p=$page"
        }
        return client.get(url, headers).use { it.asJsoup().toAnimesPage() }
    }

    override fun getFilterList(): AnimeFilterList = TioAnimeHFilters.getFilterList(origen)

    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        if (!fetchDetails && !fetchEpisodes) return SAnimeUpdate(anime = anime, episodes = episodes)

        val document = client.get("$baseUrl${anime.url}", headers).use { it.asJsoup() }
        
        val newEpisodes = if (fetchEpisodes) parseEpisodes(document, anime.url) else episodes
        val newAnime = if (fetchDetails) parseDetails(document, anime) else anime

        return SAnimeUpdate(anime = newAnime, episodes = newEpisodes)
    }

    private fun parseDetails(document: Document, anime: SAnime): SAnime = SAnime.create().apply {
        url = anime.url
        title = document.selectFirst("h1.title")?.text()?.takeIf { it.isNotEmpty() } ?: anime.title
        description = document.selectFirst("p.sinopsis")?.ownText()?.takeIf { it.isNotEmpty() } ?: anime.description
        genre = document.select("p.genres span.btn.btn-sm.btn-primary.rounded-pill a").joinToString { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.genre
        thumbnail_url = document.selectFirst(".thumb img")?.absUrl("src")?.takeIf { it.isNotEmpty() } ?: anime.thumbnail_url
        status = parseStatus(document.selectFirst("a.btn.btn-success.btn-block.status")?.text().orEmpty())
            .takeIf { it != SAnime.UNKNOWN } ?: anime.status
        initialized = true
    }

    private fun parseEpisodes(document: Document, animeUrl: String): List<SEpisode> {
        val script = document.selectFirst("script:containsData(var episodes = )")?.data()
            ?: throw Exception("Could not find the episode list. Check if there are any in WebView.")

        val episodesStr = script.substringAfter("episodes = [").substringBefore("];")
        if (episodesStr.isBlank()) return emptyList()

        val epNumList = episodesStr.split(",").mapNotNull { it.trim().toFloatOrNull() }
        val animeInfoStr = script.substringAfter("anime_info = [").substringBefore("];")
        val epSlug = animeInfoStr.replace("\"", "").split(",").getOrNull(1)?.trim()
            ?: throw Exception("Could not find anime slug.")

        return epNumList.map { epNum ->
            SEpisode.create().apply {
                setUrlWithoutDomain("/ver/$epSlug-$epNum")
                name = "Episodio $epNum"
                episode_number = epNum
            }
        }.sortedByDescending { it.episode_number }
    }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val document = client.get("$baseUrl${episode.url}", headers).use { it.asJsoup() }
        val script = document.selectFirst("script:containsData(var videos =)")?.data()
            ?: return emptyList()

        val videosStr = script.substringAfter("var videos = [[").substringBefore("]];")
        if (videosStr.isBlank()) return emptyList()

        return videosStr.split("],[")
            .mapNotNull { serverData ->
                val servers = serverData.replace("\"", "").split(",")
                if (servers.size >= 2) {
                    val serverName = servers[0].trim()
                    val serverUrl = servers[1].trim().replace("\\/", "/")
                    Hoster(hosterUrl = serverUrl, hosterName = serverName)
                } else {
                    null
                }
            }
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        val prefix = "${hoster.hosterName} - "
        
        return when (hoster.hosterName.lowercase()) {
            "voe" -> voeExtractor.videosFromUrl(url, prefix)
            "vidguard" -> vidGuardExtractor.videosFromUrl(url, prefix)
            "okru" -> okruExtractor.videosFromUrl(url, prefix)
            "yourupload" -> yourUploadExtractor.videoFromUrl(url, headers = headers, prefix = prefix)
            "mixdrop" -> mixDropExtractor.videosFromUrl(url, prefix)
            "mega" -> megaExtractor.videosFromUrl(url, prefix = "Mega: $prefix")
            else -> universalExtractor.videosFromUrl(url, headers, prefix)
        }.distinctBy { it.videoUrl }
    }

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(PREF_QUALITY_KEY, PREF_QUALITY_DEFAULT)!!
        val server = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
        
        return sortedWith(
            compareBy(
                { it.videoTitle.contains(server, ignoreCase = true) },
                { it.videoTitle.contains(quality) },
                { RESOLUTION_REGEX.find(it.videoTitle)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0 },
            ),
        ).reversed()
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        screen.addListPreference(
            key = PREF_QUALITY_KEY,
            title = "Preferred quality",
            entries = QUALITY_LIST,
            entryValues = QUALITY_LIST,
            default = PREF_QUALITY_DEFAULT,
            summary = "%s",
        )
        screen.addListPreference(
            key = PREF_SERVER_KEY,
            title = "Preferred server",
            entries = SERVER_LIST,
            entryValues = SERVER_LIST,
            default = PREF_SERVER_DEFAULT,
            summary = "%s",
        )
    }

    private fun Document.toAnimesPage(): AnimesPage = AnimesPage(
        select("ul.animes.list-unstyled.row li.col-6.col-sm-4.col-md-3.col-xl-2").mapNotNull { element ->
            val link = element.selectFirst("article a") ?: return@mapNotNull null
            SAnime.create().apply {
                setUrlWithoutDomain(link.absUrl("href"))
                title = link.selectFirst("h3")?.text().orEmpty()
                thumbnail_url = link.selectFirst("div figure img")?.absUrl("src")
            }
        },
        selectFirst(".pagination .active ~ li:not(.disabled)") != null,
    )

    private fun Document.toLatestPage(): AnimesPage = AnimesPage(
        select(".episodes li").mapNotNull { element ->
            val link = element.selectFirst("article a") ?: return@mapNotNull null
            val href = link.absUrl("href")
            val slug = if (baseUrl.contains("hentai")) "/hentai/" else "/anime/"
            val fixUrl = href.split("-").toTypedArray()
            val realUrl = fixUrl.copyOf(fixUrl.size - 1).joinToString("-").replace("/ver/", slug)
            
            SAnime.create().apply {
                setUrlWithoutDomain(realUrl)
                title = link.selectFirst("h3")?.text().orEmpty()
                thumbnail_url = link.selectFirst("div figure img")?.absUrl("src")
            }
        }.distinctBy { it.url },
        false
    )

    private fun parseStatus(statusString: String): Int {
        val status = statusString.lowercase()
        return when {
            "emision" in status || "emisi" in status -> SAnime.ONGOING
            "finalizado" in status -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
    }

    companion object {
        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080"
        private val QUALITY_LIST = listOf("1080", "720", "480", "360")
        
        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Voe"
        private val SERVER_LIST = listOf("YourUpload", "Voe", "VidGuard", "Okru", "Mega")
        
        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")
    }
}
