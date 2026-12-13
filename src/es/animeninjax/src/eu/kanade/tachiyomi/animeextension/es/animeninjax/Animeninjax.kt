package eu.kanade.tachiyomi.animeextension.es.animeninjax

import android.util.Base64
import keiyoushi.utils.firstInstanceOrNull
import androidx.preference.PreferenceScreen
import aniyomi.lib.doodextractor.DoodExtractor
import aniyomi.lib.filemoonextractor.FilemoonExtractor
import aniyomi.lib.megaextractor.MegaExtractor
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.mp4uploadextractor.Mp4uploadExtractor
import aniyomi.lib.universalextractor.UniversalExtractor
import aniyomi.lib.voeextractor.VoeExtractor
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
import keiyoushi.network.post
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.addListPreference
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.tryParse
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.SimpleDateFormat
import java.util.Locale

@Source
abstract class Animeninjax :
    AniSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val preferences by getPreferencesLazy()

    private val dateFormat = SimpleDateFormat("MMM. dd, yyyy", Locale.ENGLISH)

    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val mp4uploadExtractor by lazy { Mp4uploadExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    override fun okhttp3.OkHttpClient.Builder.configureClient(): okhttp3.OkHttpClient.Builder =
        keiyoushi.network.rateLimit(3)

    // ============================== Popular ==============================

    override suspend fun getPopularAnime(page: Int): AnimesPage {
        val document = client.get("$baseUrl/anime/page/$page/", headers).use { it.asJsoup() }
        return AnimesPage(
            document.select(POPULAR_SELECTOR).map(::animeFromElement),
            document.selectFirst(NEXT_PAGE_SELECTOR) != null,
        )
    }

    // ============================== Latest ==============================

    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        val document = client.get("$baseUrl/ver/page/$page/", headers).use { it.asJsoup() }
        return AnimesPage(
            document.select(LATEST_SELECTOR).map(::animeFromEpisodeElement),
            document.selectFirst(NEXT_PAGE_SELECTOR) != null,
        )
    }

    // ============================== Search ==============================

// Reemplazar el método getSearchAnime por:
override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
    val genre = filters.firstInstanceOrNull<Filters.GenreFilter>()?.toUriPart()
    val year = filters.firstInstanceOrNull<Filters.YearFilter>()?.toUriPart()
    val type = filters.firstInstanceOrNull<Filters.TypeFilter>()?.toUriPart()

    val url = when {
        // Búsqueda por texto tiene prioridad
        query.isNotBlank() -> {
            val builder = "$baseUrl/".toHttpUrl().newBuilder()
                .addQueryParameter("s", query)
            if (page > 1) {
                builder.addPathSegment("page").addPathSegment(page.toString())
            }
            builder.build()
        }
        // Filtro por género
        !genre.isNullOrEmpty() -> {
            "$baseUrl/genero/$genre/".toHttpUrl().newBuilder().apply {
                if (page > 1) {
                    addPathSegment("page")
                    addPathSegment(page.toString())
                }
            }.build()
        }
        // Filtro por año
        !year.isNullOrEmpty() -> {
            "$baseUrl/release/$year/".toHttpUrl().newBuilder().apply {
                if (page > 1) {
                    addPathSegment("page")
                    addPathSegment(page.toString())
                }
            }.build()
        }
        // Filtro por tipo (serie/película)
        !type.isNullOrEmpty() -> {
            "$baseUrl/$type/".toHttpUrl().newBuilder().apply {
                if (page > 1) {
                    addPathSegment("page")
                    addPathSegment(page.toString())
                }
            }.build()
        }
        // Sin filtros ni búsqueda → listado popular
        else -> {
            "$baseUrl/anime/".toHttpUrl().newBuilder().apply {
                if (page > 1) {
                    addPathSegment("page")
                    addPathSegment(page.toString())
                }
            }.build()
        }
    }

    val document = client.get(url, headers).use { it.asJsoup() }

    // Los resultados de búsqueda tienen una estructura diferente
    val animes = if (query.isNotBlank()) {
        document.select(SEARCH_RESULT_SELECTOR).map(::animeFromSearchElement)
    } else {
        document.select(POPULAR_SELECTOR).map(::animeFromElement)
    }

    return AnimesPage(
        animes,
        document.selectFirst(NEXT_PAGE_SELECTOR) != null,
    )
}
     
    override fun getFilterList(): AnimeFilterList = Filters.FILTER_LIST
    // ============================== Details + Episodes ==============================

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
        title = document.selectFirst("div.data h1")?.text()
            ?.takeIf { it.isNotEmpty() } ?: anime.title
        thumbnail_url = document.selectFirst("div.poster img")?.absUrl("src")
            ?.takeIf { it.isNotEmpty() } ?: anime.thumbnail_url
        description = document.selectFirst("div#info div.wp-content")?.text()
            ?.takeIf { it.isNotEmpty() } ?: anime.description
        genre = document.select("div.sgeneros a").joinToString { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.genre
        status = parseStatus(document)
        initialized = true
    }

    private fun parseStatus(document: Document): Int {
        val episodeCount = document.select("ul.episodios li").size
        val totalEpisodes = document.selectFirst("div.custom_fields:contains(Episodios) span.valor")?.text()
            ?.toIntOrNull() ?: 0

        return when {
            episodeCount > 0 && totalEpisodes > 0 && episodeCount >= totalEpisodes -> SAnime.COMPLETED
            episodeCount > 0 -> SAnime.ONGOING
            else -> SAnime.UNKNOWN
        }
    }

    private fun parseEpisodes(document: Document): List<SEpisode> {
        val elements = document.select("ul.episodios li")
        if (elements.isEmpty()) {
            throw Exception("Could not find the episode list. Check if there are any in WebView.")
        }

        return elements.mapNotNull { element ->
            val link = element.selectFirst("div.episodiotitle a") ?: return@mapNotNull null
            val episodeUrl = link.absUrl("href").toHttpUrlOrNull()?.encodedPath ?: return@mapNotNull null
            val episodeName = link.text().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val dateStr = element.selectFirst("span.date")?.text()

            val numberMatch = EPISODE_NUMBER_REGEX.find(element.selectFirst("div.numerando")?.text().orEmpty())
            val episodeNumber = numberMatch?.groupValues?.get(2)?.toFloatOrNull() ?: return@mapNotNull null

            SEpisode.create().apply {
                setUrlWithoutDomain(episodeUrl)
                name = episodeName
                episode_number = episodeNumber
                date_upload = dateFormat.tryParse(dateStr)
            }
        }.sortedByDescending { it.episode_number }
    }

    // ============================== Hosters ==============================

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val document = client.get("$baseUrl${episode.url}", headers).use { it.asJsoup() }

        val playerOption = document.selectFirst("li.dooplay_player_option")
            ?: return emptyList()

        val postId = playerOption.attr("data-post")
        val nume = playerOption.attr("data-nume")
        val type = playerOption.attr("data-type")

        val embedUrl = fetchEmbedUrl(postId, nume, type) ?: return emptyList()
        val iframeDoc = client.get(embedUrl, headers).use { it.asJsoup() }

        val mspDataScript = iframeDoc.selectFirst("script#msp-data")?.data()
            ?: return emptyList()

        val mspJson = JSONObject(mspDataScript)
        val pk = mspJson.optString("pk", "")
        if (pk.isBlank()) return emptyList()

        val preferredLang = preferences.getString(PREF_LANG_KEY, PREF_LANG_DEFAULT)!!
        val hosters = mutableListOf<Hoster>()

        val langs = mspJson.optJSONArray("langs") ?: return emptyList()

        for (i in 0 until langs.length()) {
            val lang = langs.getJSONObject(i)
            val langCode = lang.optString("code", "")
            val langName = lang.optString("name", "")

            if (preferredLang != "all" && langCode != preferredLang) continue

            val items = lang.optJSONArray("items") ?: continue

            for (j in 0 until items.length()) {
                val server = items.getJSONObject(j)
                val serverName = server.optString("name", "Server")
                val encodedUrl = server.optString("url", "")
                if (encodedUrl.isBlank()) continue

                val realUrl = decodeUrl(encodedUrl, pk)
                if (realUrl.isBlank()) continue

                val langLabel = when (langCode) {
                    "LAT" -> "LAT"
                    "ES" -> "CAST"
                    "SUB" -> "JAP"
                    else -> langCode
                }

                hosters.add(
                    Hoster(
                        hosterUrl = realUrl,
                        hosterName = "$serverName ($langLabel)",
                        internalData = serverName.lowercase(),
                    ),
                )
            }
        }

        return hosters
    }

    private suspend fun fetchEmbedUrl(postId: String, nume: String, type: String): String? {
        val formBody = FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", postId)
            .add("nume", nume)
            .add("type", type)
            .build()

        return client.post("$baseUrl/wp-admin/admin-ajax.php", formBody, headers)
            .use { response ->
                runCatching {
                    val json = JSONObject(response.body.string())
                    json.optString("embed_url", "").takeIf { it.isNotEmpty() }
                }.getOrNull()
            }
    }

    override fun List<Hoster>.sortHosters(): List<Hoster> {
        val server = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
        return sortedByDescending { it.hosterName.lowercase().contains(server.lowercase()) }
    }

    // ============================== Videos ==============================

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        val serverName = hoster.internalData.orEmpty()
        val prefix = "${hoster.hosterName} - "

        return when {
            "voe" in serverName -> voeExtractor.videosFromUrl(url, prefix)
            "filemoon" in serverName -> filemoonExtractor.videosFromUrl(url, prefix = prefix)
            "doodstream" in serverName -> doodExtractor.videosFromUrl(url, prefix)
            "mp4upload" in serverName -> mp4uploadExtractor.videosFromUrl(url, headers, prefix = prefix)
            "mega" in serverName -> megaExtractor.videosFromUrl(url, prefix)
            "mixdrop" in serverName -> mixDropExtractor.videosFromUrl(url, prefix = prefix)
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

    // ============================== Preferences ==============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        screen.addListPreference(
            key = PREF_SERVER_KEY,
            title = "Preferred server",
            entries = SERVER_NAMES,
            entryValues = SERVER_NAMES,
            default = PREF_SERVER_DEFAULT,
            summary = "%s",
        )

        screen.addListPreference(
            key = PREF_QUALITY_KEY,
            title = "Preferred quality",
            entries = PREF_QUALITY_ENTRIES,
            entryValues = PREF_QUALITY_VALUES,
            default = PREF_QUALITY_DEFAULT,
            summary = "%s",
        )

        screen.addListPreference(
            key = PREF_LANG_KEY,
            title = "Preferred language",
            entries = PREF_LANG_ENTRIES,
            entryValues = PREF_LANG_VALUES,
            default = PREF_LANG_DEFAULT,
            summary = "%s",
        )
    }

    // ============================== Helpers ==============================

    private fun animeFromElement(element: Element): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(element.selectFirst("div.data h3 a")!!.absUrl("href"))
        title = element.selectFirst("div.data h3 a")!!.text()
        thumbnail_url = element.selectFirst("div.poster img")?.absUrl("src")
    }

    private fun animeFromEpisodeElement(element: Element): SAnime = SAnime.create().apply {
        val episodeUrl = element.selectFirst("div.poster a")!!.absUrl("href")
        val httpUrl = episodeUrl.toHttpUrlOrNull() ?: return@apply
        val slug = httpUrl.pathSegments.getOrNull(1)
            ?.let { EPISODE_SLUG_REGEX.replace(it, "") }
            ?.takeIf { it.isNotEmpty() }

        if (slug != null) {
            url = "/anime/$slug/"
        } else {
            url = episodeUrl
        }

        title = element.selectFirst("div.data h3")?.text().orEmpty()
        thumbnail_url = element.selectFirst("div.poster img")?.absUrl("src")
    }

    private fun animeFromSearchElement(element: Element): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(element.selectFirst("a")!!.absUrl("href"))
        title = element.selectFirst("a")?.text().orEmpty()
        thumbnail_url = element.selectFirst("img")?.absUrl("src")
    }

    private fun decodeUrl(encoded: String, pk: String): String {
        return runCatching {
            val bin = Base64.decode(encoded, Base64.DEFAULT)
            val out = StringBuilder(bin.size)
            for (i in bin.indices) {
                val xorByte = bin[i].toInt() xor pk[i % pk.length].code
                out.append(xorByte.toChar())
            }
            out.toString()
        }.getOrDefault("")
    }

    companion object {
        private const val POPULAR_SELECTOR = "div#archive-content article.item.tvshows"
        private const val LATEST_SELECTOR = "div#archive-content article.item.se.episodes"
        private const val SEARCH_SELECTOR = "div.result-item, article.w_item_a"
        private const val SEARCH_RESULT_SELECTOR = "div.result-item article"
        private fun animeFromSearchElement(element: Element): SAnime = SAnime.create().apply {
           val link = element.selectFirst("a[href]") ?: return@apply
           setUrlWithoutDomain(link.absUrl("href"))
           title = element.selectFirst("div.details div.title a")?.text()
               ?: element.selectFirst("a")?.text().orEmpty()
           thumbnail_url = element.selectFirst("img")?.absUrl("src")
        }
        
        private const val NEXT_PAGE_SELECTOR = "div.pagination a.arrow_pag"

        private val EPISODE_NUMBER_REGEX = Regex("""(\d+)\s*-\s*(\d+)""")
        private val EPISODE_SLUG_REGEX = Regex("""-episodio-\d+$""")
        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")

        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Voe"
        private val SERVER_NAMES = listOf(
            "Voe", "Mp4Upload", "FileMoon", "DoodStream",
            "MixDrop", "Mega", "SaveFiles", "Byseraguci",
        )

        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080"
        private val PREF_QUALITY_ENTRIES = listOf("1080p", "720p", "480p", "360p")
        private val PREF_QUALITY_VALUES = listOf("1080", "720", "480", "360")

        private const val PREF_LANG_KEY = "preferred_language"
        private const val PREF_LANG_DEFAULT = "all"
        private val PREF_LANG_ENTRIES = listOf("Todos", "Audio Latino (LAT)", "Castellano (CAST)", "Subtitulado (JAP)")
        private val PREF_LANG_VALUES = listOf("all", "LAT", "ES", "SUB")
    }
}
