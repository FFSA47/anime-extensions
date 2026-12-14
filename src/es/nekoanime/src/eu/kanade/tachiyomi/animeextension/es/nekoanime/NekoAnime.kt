package eu.kanade.tachiyomi.animeextension.es.nekoanime

import android.content.SharedPreferences
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import keiyoushi.network.rateLimit
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.get
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import java.text.SimpleDateFormat
import java.util.Locale

@Source
abstract class NekoAnime :
    AniSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val preferences: SharedPreferences by getPreferencesLazy()
    private val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3)

    private fun apiHeaders(referer: String = baseUrl): Headers = headers.newBuilder()
        .set("Accept", "application/json, text/plain, */*")
        .set("Accept-Language", "es-ES,es;q=0.9")
        .set("Referer", referer)
        .set("X-Requested-With", "XMLHttpRequest")
        .build()

    // ============================== Popular ===============================

    override suspend fun getPopularAnime(page: Int): AnimesPage {
        if (page > 1) return AnimesPage(emptyList(), false)
        return client.get(baseUrl, headers).use { popularParse(it) }
    }

    private fun popularParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select("article.item.animes").map { element ->
            SAnime.create().apply {
                setUrlWithoutDomain(element.selectFirst("a[href]")!!.absUrl("href"))
                title = element.selectFirst("h3.serie")?.text()
                    ?: element.selectFirst(".title")?.text().orEmpty()
                thumbnail_url = element.selectFirst("img")?.absUrl("src")
            }
        }.filter { it.title.isNotBlank() && it.url.isNotBlank() }
        return AnimesPage(animes, false)
    }

    // =============================== Latest ===============================

    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        if (page > 1) return AnimesPage(emptyList(), false)
        return client.get(baseUrl, headers).use { latestParse(it) }
    }

    private fun latestParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val episodes = document.select("article.episode").map { element ->
            SAnime.create().apply {
                val href = element.selectFirst("a[href]")!!.absUrl("href")
                val slug = href.toHttpUrl().pathSegments.firstOrNull().orEmpty()
                setUrlWithoutDomain("/$slug/")
                title = element.selectFirst("h3.serie")?.text().orEmpty()
                thumbnail_url = element.selectFirst("img")?.absUrl("src")
            }
        }.filter { it.title.isNotBlank() && it.url.isNotBlank() }
            .distinctBy { it.url }
        return AnimesPage(episodes, false)
    }

    // =============================== Search ===============================

    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage {
        val genreFilter = filters.firstInstanceOrNull<Filters.GenreFilter>()
        val genreSlug = genreFilter?.let { Filters.getGenreSlug(it) } ?: ""

        val url = when {
            query.isNotBlank() -> "$baseUrl/search/${query.encodeUrl()}/$page/"
            genreSlug.isNotBlank() -> "$baseUrl/genre/$genreSlug/$page/"
            else -> "$baseUrl/page/$page/"
        }

        return client.get(url, headers).use { searchParse(it) }
    }

    private fun searchParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select("div.result-item article").map { element ->
            SAnime.create().apply {
                setUrlWithoutDomain(element.selectFirst("a[href]")!!.absUrl("href"))
                title = element.selectFirst(".title a")?.text().orEmpty()
                thumbnail_url = element.selectFirst(".thumbnail img")?.absUrl("src")
                val statusText = element.selectFirst(".st_finished, .st_emission")?.text().orEmpty()
                status = parseStatus(statusText)
            }
        }.filter { it.title.isNotBlank() && it.url.isNotBlank() }

        val hasNextPage = document.selectFirst(".pagination a.inactive") != null
        return AnimesPage(animes, hasNextPage)
    }

    override fun getFilterList(): AnimeFilterList = Filters.FILTER_LIST

    // =========================== Anime Details ============================

    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        if (!fetchDetails && !fetchEpisodes) return SAnimeUpdate(anime = anime, episodes = episodes)

        val response = client.get("$baseUrl${anime.url}", headers)
        val document = response.use { it.asJsoup() }

        val newEpisodes = if (fetchEpisodes) parseEpisodes(document, anime.url) else episodes
        val newAnime = if (fetchDetails) parseDetails(document, anime) else anime

        return SAnimeUpdate(anime = newAnime, episodes = newEpisodes)
    }

    private fun parseDetails(document: Document, anime: SAnime): SAnime = SAnime.create().apply {
        url = anime.url
        title = document.selectFirst("h1.anim-title")?.text()
            ?.takeIf { it.isNotBlank() } ?: anime.title
        thumbnail_url = document.selectFirst(".anim-img figure img")?.absUrl("src")
            ?.takeIf { it.isNotBlank() } ?: anime.thumbnail_url
        description = document.selectFirst(".synopsis p")?.text()
            ?.takeIf { it.isNotBlank() } ?: anime.description
        genre = document.select(".cont-genres a").joinToString { it.text() }
            .takeIf { it.isNotBlank() } ?: anime.genre
        status = document.selectFirst(".air_status")?.text().let(::parseStatus)
            .takeIf { it != SAnime.UNKNOWN } ?: anime.status
        initialized = true
    }

    private fun parseEpisodes(document: Document, animeUrl: String): List<SEpisode> {
        val script = document.selectFirst("script:containsData(var li =)")?.data()
            ?: throw Exception("No se encontró la lista de episodios. Verifica en WebView.")

        val episodesArray = script.jsArray("li")
            ?: throw Exception("No se encontró la lista de episodios. Verifica en WebView.")

        val slug = animeUrl.trim('/').substringBefore('/')

        return episodesArray.mapNotNull { entry ->
            val row = entry as? JsonArray ?: return@mapNotNull null
            if (row.size < 3) return@mapNotNull null

            val episodeNumber = row.getOrNull(1)?.jsonPrimitive?.content?.toIntOrNull()
                ?: return@mapNotNull null
            val hash = row.getOrNull(2)?.jsonPrimitive?.content ?: return@mapNotNull null

            SEpisode.create().apply {
                url = "/$slug/$episodeNumber/"
                name = "Episodio $episodeNumber"
                episode_number = episodeNumber.toFloat()
                scanlator = hash.take(8)
            }
        }.sortedByDescending { it.episode_number }
    }

    // ============================ Hosters =============================

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val episodeUrl = "$baseUrl${episode.url}"
        val document = client.get(episodeUrl, headers).use { it.asJsoup() }

        val nekocode = document.selectFirst("meta[property=nekocode]")
            ?.attr("content")
            ?: throw Exception("No se encontró el código de verificación (nekocode).")

        val formBody = FormBody.Builder()
            .add("FirstGet", "true")
            .add("InfoApi", "true")
            .add("nekocode", nekocode)
            .build()

        val request = Request.Builder()
            .url(episodeUrl)
            .post(formBody)
            .headers(apiHeaders(episodeUrl))
            .build()

        val response = client.newCall(request).awaitSuccess()
        val apiResponse = response.use { it.parseAs<ServersApiResponse>() }

        val serversJson = apiResponse.servers
        val serversArray = serversJson.parseAs<JsonArray>()

        return serversArray.mapIndexed { index, serverEntry ->
            val server = serverEntry.jsonArray
            val src = server.getOrNull(0)?.jsonPrimitive?.content ?: ""
            val label = server.getOrNull(1)?.jsonPrimitive?.content ?: "Servidor ${index + 1}"
            val srvid = server.getOrNull(2)?.jsonPrimitive?.content ?: index.toString()

            Hoster(
                hosterName = label.ifBlank { "Servidor ${index + 1}" },
                hosterUrl = src,
                internalData = "$srvid|$nekocode|${episode.url}",
            )
        }
    }

    override fun List<Hoster>.sortHosters(): List<Hoster> {
        val preferred = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
        return sortedByDescending { it.hosterName == preferred }
    }

    // ============================ Videos ==============================

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val parts = hoster.internalData.split("|")
        if (parts.size < 3) return emptyList()

        val srvid = parts[0]
        val nekocode = parts[1]
        val episodeUrl = parts[2]
        val fullUrl = "$baseUrl$episodeUrl"

        val formBody = FormBody.Builder()
            .add("srvid", srvid)
            .add("src", hoster.hosterUrl)
            .add("nekocode", nekocode)
            .build()

        val request = Request.Builder()
            .url(fullUrl)
            .post(formBody)
            .headers(apiHeaders(fullUrl))
            .build()

        val response = client.newCall(request).awaitSuccess()
        val videoData = response.use { it.parseAs<VideoApiResponse>() }

        if (!videoData.local || videoData.server.isBlank()) return emptyList()

        val videoUrl = buildString {
            append(videoData.server)
            append(videoData.slash)
            append(videoData.type)
            append(videoData.slash)
            append(videoData.id)
            append(videoData.slash)
            append(videoData.numbercod)
            append(videoData.slash)
            append(videoData.session)
            append(videoData.slash)
        }

        val qualityLabel = "${hoster.hosterName} - ${if (videoData.hls) "HLS" else "MP4"}"

        return listOf(
            Video(
                videoUrl = "",
                videoTitle = qualityLabel,
                internalData = videoUrl,
                initialized = false,
            )
        )
    }

    override fun List<Video>.sortVideos(): List<Video> {
        val preferredServer = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
        val preferredQuality = preferences.getString(PREF_QUALITY_KEY, PREF_QUALITY_DEFAULT)!!

        return sortedWith(
            compareByDescending<Video> { it.videoTitle.contains(preferredServer) }
                .thenByDescending { it.videoTitle.contains(preferredQuality) },
        )
    }

    override suspend fun fetchResolvedVideo(video: Video): Video {
        val url = video.internalData
        if (url.isBlank()) return video

        val videoHeaders = headers.newBuilder()
            .set("Referer", "$baseUrl/")
            .set("Origin", baseUrl)
            .build()

        return video.copy(
            videoUrl = url,
            initialized = true,
            headers = videoHeaders,
        )
    }

    // ============================ Settings ============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ListPreference(screen.context).apply {
            key = PREF_SERVER_KEY
            title = "Servidor preferido"
            entries = SERVER_ENTRIES
            entryValues = SERVER_ENTRIES
            setDefaultValue(PREF_SERVER_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = PREF_QUALITY_KEY
            title = "Calidad preferida"
            entries = QUALITY_ENTRIES
            entryValues = QUALITY_ENTRIES
            setDefaultValue(PREF_QUALITY_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)
    }

    // ============================ Utilities ============================

    private fun parseStatus(status: String?): Int {
        val s = status?.lowercase().orEmpty()
        return when {
            "emis" in s || "ongoing" in s -> SAnime.ONGOING
            "finalizado" in s || "finished" in s || "completed" in s -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
    }

    private fun String.encodeUrl(): String =
        java.net.URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    private fun String.jsArray(variable: String): JsonArray? {
        val marker = "var $variable = ["
        if (!contains(marker)) return null
        val raw = substringAfter(marker)
        if (!raw.contains("];")) return null
        val content = raw.substringBefore("];")
            .replace(TRAILING_COMMA_REGEX, "$1")
            .trim()
            .removeSuffix(",")
        return runCatching { "[$content]".parseAs<JsonArray>() }.getOrNull()
    }

    private fun Response.asJsoup(): Document = use { org.jsoup.Jsoup.parse(it.body.string()) }

    companion object {
        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Servidor 1"
        private val SERVER_ENTRIES = arrayOf(
            "Servidor 1",
            "Servidor 2",
            "Servidor 3",
            "Servidor 4",
            "Servidor 5",
        )

        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "HLS"
        private val QUALITY_ENTRIES = arrayOf("HLS", "MP4")

        private val TRAILING_COMMA_REGEX = Regex(""",\s*([\]}])""")
    }
}

// ============================ Data Classes (DTOs) ============================

@Serializable
data class ServersApiResponse(
    val servers: String,
    val randomApiKey: String = "",
    val userEpisode: UserEpisodeDto? = null,
    val data: AnimeDataDto? = null,
    val episodes: String = "[]",
)

@Serializable
data class UserEpisodeDto(
    val isViewed: Boolean = false,
    val playPosition: Long = 0,
    val duration: Long = 0,
)

@Serializable
data class AnimeDataDto(
    val title: String = "",
    val type: String = "",
    val source: String = "",
)

@Serializable
data class VideoApiResponse(
    val local: Boolean = false,
    val server: String = "",
    val slash: String = "/",
    val type: String = "",
    val id: String = "",
    val numbercod: String = "",
    val session: String = "",
    val hls: Boolean = false,
)
