package eu.kanade.tachiyomi.animeextension.es.nekoanime

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import keiyoushi.annotation.Source
import keiyoushi.network.rateLimit
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import org.jsoup.Jsoup
import keiyoushi.utils.parseAs
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.nodes.Document

@Source
abstract class NekoAnime : AniSource() {

    override val supportsLatest = true

    private val json = Json { ignoreUnknownKeys = true }

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder =
        rateLimit(5).cookieJar(MemoryCookieJar())

    private fun htmlHeaders(referer: String = "$baseUrl/"): Headers = headers.newBuilder()
        .set("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .set("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
        .set("Referer", referer)
        .build()

    // ============================== Popular ==============================
    override suspend fun getPopularAnime(page: Int): AnimesPage {
        val url = if (page == 1) {
            "$baseUrl/genre/accion/"
        } else {
            "$baseUrl/genre/accion/$page/"
        }
        return fetchDocument(url).toResultsPage()
    }

    // =============================== Latest ==============================
    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        if (page > 1) return AnimesPage(emptyList(), false)
        return fetchDocument("$baseUrl/").toHomePage()
    }

    // =============================== Search ==============================
    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage {
        val genreState = filters.filterIsInstance<GenreFilter>().firstOrNull()?.state ?: 0
        val genreSlug = GenreFilter.slugOf(genreState)

        return when {
            query.isNotBlank() -> {
                val q = query.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                val url = buildString {
                    append(baseUrl).append("/search/").append(q).append("/")
                    if (page > 1) append("$page/")
                }
                fetchDocument(url).toResultsPage()
            }
            genreSlug != null -> {
                val url = buildString {
                    append(baseUrl).append("/genre/").append(genreSlug).append("/")
                    if (page > 1) append("$page/")
                }
                fetchDocument(url).toResultsPage()
            }
            else -> getPopularAnime(page)
        }
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(GenreFilter())

    // =========================== Anime Details ===========================
    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        if (!fetchDetails && !fetchEpisodes) {
            return SAnimeUpdate(anime = anime, episodes = episodes)
        }
        val document = fetchDocument("$baseUrl${anime.url}")
        val newAnime = if (fetchDetails) parseDetails(document, anime) else anime
        val newEpisodes = if (fetchEpisodes) parseEpisodes(document, anime.url) else episodes
        return SAnimeUpdate(anime = newAnime, episodes = newEpisodes)
    }

    private fun parseDetails(document: Document, anime: SAnime): SAnime = SAnime.create().apply {
        url = anime.url
        title = document.selectFirst("h1.anim-title")?.text()
            ?.takeIf { it.isNotEmpty() } ?: anime.title
        thumbnail_url = document.selectFirst("div.anim-img img[src]")?.absUrl("src")
            ?: document.selectFirst("meta[property=og:image]")?.attr("content")
                ?.takeIf { it.isNotEmpty() }
            ?: anime.thumbnail_url
        description = document.select("div.synopsis > p")
            .joinToString("\n") { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.description
        genre = document.select("nav.cont-genres > a.lnk-genre")
            .joinToString { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.genre
        status = parseStatus(document.selectFirst("p.ani-status > span.air_status")?.text() ?: "")
            .takeIf { it != SAnime.UNKNOWN } ?: anime.status
        initialized = true
    }

    private fun parseEpisodes(document: Document, animeUrl: String): List<SEpisode> {
        val scriptText = document.select("script")
            .firstOrNull { it.data().contains("var li") }
            ?.data()
            ?: throw Exception("No se encontró la lista de episodios")
        val arrayStr = EPISODES_REGEX.find(scriptText)?.groupValues?.get(1)
            ?: throw Exception("Formato inesperado de la lista de episodios")
        val array = arrayStr.parseAs<JsonArray>()
        val slug = animeUrl.trimEnd('/')

        return array.mapNotNull { row ->
            val arr = row as? JsonArray ?: return@mapNotNull null
            val num = arr.getOrNull(1)
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?.toIntOrNull()
                ?: return@mapNotNull null
            val hash = arr.getOrNull(2)
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?: return@mapNotNull null
            SEpisode.create().apply {
                url = "$slug/$num/"
                name = "Episodio $num"
                episode_number = num.toFloat()
                date_upload = 0L
                preview_url = "$CDN_BASE$hash.webp"
            }
        }.sortedBy { it.episode_number }
    }

    // ============================ Video Links =============================
    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val episodeUrl = "$baseUrl${episode.url}"
        val document = fetchDocument(episodeUrl)
        val nekocode = document.selectFirst("meta[property=nekocode]")
            ?.attr("content")
            ?.takeIf { it.isNotEmpty() }
            ?: throw Exception("No se encontró nekocode en la página del episodio")

        val fields = mapOf(
            "FirstGet" to "true",
            "InfoApi" to "true",
            "nekocode" to nekocode,
        )
        val body = postMultipart(episodeUrl, fields)
        val parsed = json.decodeFromString<FirstResponse>(body)
        val serversArray = parsed.servers.parseAs<JsonArray>()

        return serversArray.mapNotNull { entry ->
            val row = entry as? JsonArray ?: return@mapNotNull null
            val name = row.getOrNull(0)
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?: return@mapNotNull null
            val quality = row.getOrNull(1)
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?: ""
            val srvid = row.getOrNull(2)
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?: return@mapNotNull null
            val internal = json.encodeToString(
                HosterInternal(
                    episodeUrl = episode.url,
                    src = name,
                    srvid = srvid,
                    nekocode = parsed.randomApiKey,
                ),
            )
            Hoster(
                hosterUrl = episodeUrl,
                hosterName = "$name $quality".trim(),
                internalData = internal,
            )
        }
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        if (hoster.internalData.isBlank()) return emptyList()
        val internal = json.decodeFromString<HosterInternal>(hoster.internalData)
        val episodeUrl = "$baseUrl${internal.episodeUrl}"

        val fields = mapOf(
            "srvid" to internal.srvid,
            "src" to internal.src,
            "nekocode" to internal.nekocode,
        )
        val body = postMultipart(episodeUrl, fields)
        val video = json.decodeFromString<VideoResponse>(body)

        if (!video.local || video.server.isEmpty()) return emptyList()

        val streamUrl = buildString {
            append(video.server)
            append(video.slash)
            append(video.type)
            append(video.slash)
            append(video.id)
            append(video.slash)
            append(video.numbercod)
            append(video.slash)
            append(video.session)
            append(video.slash)
        }

        val cookies = client.cookieJar.loadForRequest(episodeUrl.toHttpUrl())
        val streamHeaders = headers.newBuilder()
            .set("Referer", "$baseUrl/")
            .set("Origin", baseUrl)
            .set("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
            .apply {
                if (cookies.isNotEmpty()) {
                    set("Cookie", cookies.joinToString("; ") { "${it.name}=${it.value}" })
                }
            }
            .build()

        return listOf(
            Video(
                videoUrl = streamUrl,
                videoTitle = hoster.hosterName,
                headers = streamHeaders,
            ),
        )
    }

    // ============================== Helpers ================================
private suspend fun fetchDocument(url: String): Document {
    val request = Request.Builder().url(url).headers(htmlHeaders(url)).build()
    return client.newCall(request).execute().use { response ->
        Jsoup.parse(response.body?.string().orEmpty(), url)
    }
}

    private fun postMultipart(url: String, fields: Map<String, String>): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .apply { fields.forEach { (k, v) -> addFormDataPart(k, v) } }
            .build()
        val requestHeaders = headers.newBuilder()
            .set("X-Requested-With", "XMLHttpRequest")
            .set("Referer", url)
            .set("Origin", baseUrl)
            .set("Accept", "application/json, text/javascript, */*; q=0.01")
            .set("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
            .build()
        val request = Request.Builder()
            .url(url)
            .headers(requestHeaders)
            .post(body)
            .build()
        return client.newCall(request).execute().use { it.body?.string().orEmpty() }
    }

    private fun Document.toHomePage(): AnimesPage {
        val animes = select("div#dt-animes article.item.animes").map { article ->
            SAnime.create().apply {
                val link = article.selectFirst("div.poster a[href]")
                    ?: article.selectFirst("a[href]")!!
                setUrlWithoutDomain(link.absUrl("href"))
                title = article.selectFirst("h3.serie")?.text()
                    ?: article.selectFirst("div.title")?.text()
                    ?: link.text()
                thumbnail_url = article.selectFirst("div.poster img[src]")?.absUrl("src")
            }
        }
        return AnimesPage(animes, false)
    }

    private fun Document.toResultsPage(): AnimesPage {
        val animes = select("div.search-page div.result-item article").map { article ->
            SAnime.create().apply {
                val link = article.selectFirst("div.image a[href]")
                    ?: article.selectFirst("a[href]")!!
                setUrlWithoutDomain(link.absUrl("href"))
                title = article.selectFirst("div.title a")?.text()
                    ?: article.selectFirst("div.title")?.text()
                    ?: link.text()
                thumbnail_url = article.selectFirst("div.image img[src]")?.absUrl("src")
                status = when {
                    article.selectFirst("span.st_finished") != null -> SAnime.COMPLETED
                    article.selectFirst("span.st_ongoing") != null -> SAnime.ONGOING
                    else -> SAnime.UNKNOWN
                }
            }
        }
        val hasNext = selectFirst("div.pagination a.arrow_pag") != null
        return AnimesPage(animes, hasNext)
    }

    private fun parseStatus(value: String): Int {
        val s = value.lowercase()
        return when {
            "emis" in s || "ongoing" in s -> SAnime.ONGOING
            "finalizado" in s || "finished" in s -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
    }

    companion object {
        private const val CDN_BASE = "https://cdn.nekoanime.mx/assets/images/videos/neko_"
        private val EPISODES_REGEX = Regex("""var\s+li\s*=\s*(\[.*]);""", RegexOption.DOT_MATCHES_ALL)
    }

    private class MemoryCookieJar : CookieJar {
        private val store = mutableMapOf<String, List<Cookie>>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            store[url.host] = cookies
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store[url.host].orEmpty()
    }
}
