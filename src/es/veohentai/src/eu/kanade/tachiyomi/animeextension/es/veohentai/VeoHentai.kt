package eu.kanade.tachiyomi.animeextension.es.veohentai

import android.util.Base64
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonString
import keiyoushi.utils.tryParse
import kotlinx.coroutines.delay
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@Source
abstract class VeoHentai : AniSource() {

    override val supportsLatest = true

    private val dateFormat = SimpleDateFormat("d MMM yyyy", Locale("es")).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    // ============================== Popular ===============================

    override suspend fun getPopularAnime(page: Int): AnimesPage =
        client.get("$baseUrl/explorar/?orden=vistas&pagina=$page", headers)
            .use { it.asJsoup().toAnimesPage() }

    // =============================== Latest ===============================

    override suspend fun getLatestUpdates(page: Int): AnimesPage =
        client.get("$baseUrl/explorar/?pagina=$page", headers)
            .use { it.asJsoup().toAnimesPage() }

    // =============================== Search ===============================

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val genre = Filters.genreSlug(filters)
        return when {
            query.isNotBlank() -> {
                val url = baseUrl.toHttpUrl().newBuilder()
                    .addPathSegment("buscar")
                    .addQueryParameter("q", query)
                    .build()
                client.get(url, headers).use { it.asJsoup().toAnimesPageNoPaging() }
            }
            genre != null -> client.get("$baseUrl/genero/$genre/?pagina=$page", headers)
                .use { it.asJsoup().toAnimesPage() }
            else -> getPopularAnime(page)
        }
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
        val document = client.get("$baseUrl${anime.url}", headers).use { it.asJsoup() }
        return SAnimeUpdate(
            anime = if (fetchDetails) parseDetails(document, anime) else anime,
            episodes = if (fetchEpisodes) parseEpisodes(anime.url, document) else episodes,
        )
    }

    private fun parseDetails(document: Document, anime: SAnime): SAnime = SAnime.create().apply {
        url = anime.url
        title = document.selectFirst("article h1")?.text()
            ?.takeIf { it.isNotEmpty() } ?: anime.title
        thumbnail_url = document.selectFirst("meta[property=og:image]")?.attr("content")
            ?.takeIf { it.isNotEmpty() }
            ?: document.selectFirst("article img[src^=/media/]")?.absUrl("src")
                ?.takeIf { it.isNotEmpty() }
            ?: anime.thumbnail_url
        description = document.select(".prose-vh p").joinToString("\n\n") { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.description
        genre = document.select("article a[href^=/genero/]").joinToString { it.text() }
            .takeIf { it.isNotEmpty() } ?: anime.genre
        author = document.selectFirst("dt:contains(Estudio)")?.parent()?.selectFirst("dd a")?.text()
            ?.takeIf { it.isNotEmpty() } ?: anime.author
        status = SAnime.UNKNOWN
        update_strategy = AnimeUpdateStrategy.ONLY_FETCH_ONCE
        initialized = true
    }

    private fun parseEpisodes(animeUrl: String, document: Document): List<SEpisode> = listOf(
        SEpisode.create().apply {
            episode_number = 1f
            name = "Capítulo"
            url = animeUrl
            date_upload = dateFormat.tryParse(
                document.selectFirst("dt:contains(Subido)")?.parent()?.selectFirst("dd")?.text(),
            )
        },
    )

    // ============================ Video Links =============================

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val episodeUrl = "$baseUrl${episode.url}"
        val document = client.get(episodeUrl, headers).use { it.asJsoup() }

        val frame = document.selectFirst(".episode-player iframe")
            ?: document.select("iframe[src]").firstOrNull { it.absUrl("src").startsWith("http") }
        val playerPageUrl = frame?.absUrl("src")?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val playerHost = playerPageUrl.toHttpUrlOrNull()?.host ?: return emptyList()

        // The player fingerprint must match the UA sent to the challenge endpoint
        val playerHeaders = headers.newBuilder()
            .set("User-Agent", MOBILE_UA)
            .set("Referer", episodeUrl)
            .build()

        val playerPage = client.get(playerPageUrl, playerHeaders).use { it.asJsoup() }
        val dataId = playerPage.selectFirst("li[data-id]")?.attr("data-id") ?: return emptyList()
        val embedUrl = if (dataId.startsWith("http")) dataId else "https://$playerHost$dataId"
        val embedHeaders = playerHeaders.newBuilder().set("Referer", playerPageUrl).build()
        val embedPage = client.get(embedUrl, embedHeaders).use { it.asJsoup() }

        val subs = embedUrl.toHttpUrlOrNull()?.queryParameter("s")?.decodeBase64()
            ?.takeIf { it.startsWith("http") }
            ?.let { listOf(Track(it, "Español")) }
            ?: emptyList()

        val videoUrl = resolveChallengeUrl(embedPage, playerHost, embedHeaders)
            ?: legacyVideoUrl(embedPage)
            ?: return emptyList()

        val video = Video(
            videoUrl = videoUrl,
            videoTitle = "VeoHentai",
            headers = playerHeaders.newBuilder().set("Referer", "https://$playerHost/").build(),
            subtitleTracks = subs,
        )

        return listOf(
            Hoster(hosterUrl = episode.url, hosterName = "VeoHentai", videoList = listOf(video)),
        )
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty()

    /**
     * The signed url is issued by get-video-url-v2.php. The client only has to collect the
     * challenge parts from the DOM and solve a SHA-256 proof of work; the server computes the HMAC.
     */
    private suspend fun resolveChallengeUrl(
        page: Document,
        host: String,
        embedHeaders: Headers,
    ): String? {
        val startedAt = System.currentTimeMillis()

        val payload = page.select("script").firstOrNull { it.data().contains("window._pV") }?.data()
            ?: return null
        val fields = PV_FIELD_REGEX.findAll(payload)
            .associate { it.groupValues[1] to it.groupValues[2] }
        val vid = fields["vid"] ?: return null

        val solverUrl = page.selectFirst("script[src*=player-core]")?.absUrl("src")
            ?.takeIf { it.isNotEmpty() } ?: return null
        val solver = client.get(solverUrl, embedHeaders).use { it.body.string() }

        // Variable names are randomized per request; the param list maps them back
        val vars = SOLVER_VAR_REGEX.findAll(solver)
            .associate { it.groupValues[1] to it.groupValues[2] }
        val paramVars = SOLVER_PARAM_REGEX.findAll(solver)
            .associate { it.groupValues[1] to it.groupValues[2] }
        val sc = vars[paramVars["sc"]] ?: return null
        val rid = vars[paramVars["rid"]] ?: return null

        val ids = CHALLENGE_ID_REGEX.findAll(solver).map { it.groupValues[1] }.toList()
        val indices = PART_INDEX_REGEX.findAll(solver)
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
        val attrs = PART_ATTR_REGEX.findAll(solver)
            .associate { it.groupValues[1] to it.groupValues[2] }

        fun part(name: String): String? {
            val index = indices[name] ?: return null
            val id = ids.getOrNull(index - 1) ?: return null
            val element = page.getElementById(id) ?: return null
            val attr = attrs[name]
            val value = when {
                attr != null -> element.attr(attr)
                name == "p2" -> element.attr("value")
                else -> element.text().ifEmpty { element.html().trim() }
            }
            return value.takeIf { it.isNotEmpty() }
        }

        val p1 = part("p1") ?: return null
        val p2 = part("p2") ?: return null
        val p3 = part("p3") ?: return null
        val p4 = part("p4") ?: return null
        val ts = part("ts") ?: return null
        if (listOf(p1, p2, p3, p4).any { it.length != 8 }) return null

        val pow = solvePow(p1 + p2 + p3 + p4 + ts) ?: return null

        val elapsed = System.currentTimeMillis() - startedAt
        if (elapsed < MIN_ELAPSED_MS) delay(MIN_ELAPSED_MS - elapsed)

        val fingerprint = PlayerFingerprint(
            t = System.currentTimeMillis() - startedAt,
            mm = emptyList(),
            tm = listOf(listOf(207, 431, 318), listOf(211, 438, 902)),
            cl = listOf(listOf(207, 431, 1044)),
            kp = emptyList(),
            sc = emptyList(),
            i = 1,
            mc = 0,
            tc = 2,
            cc = 1,
            kc = 0,
            b = browserInfo(),
        ).toJsonString()

        // URLSearchParams semantics: URLEncoder matches it, addQueryParameter would leave '+' raw
        val query = listOf(
            "vid" to vid,
            "c" to (fields["ct"] ?: ""),
            "p1" to p1,
            "p2" to p2,
            "p3" to p3,
            "p4" to p4,
            "t" to ts,
            "sc" to sc,
            "rid" to rid,
            "fp" to Base64.encodeToString(fingerprint.toByteArray(), Base64.NO_WRAP),
            "df" to "",
            "pow" to pow,
            "pid" to (fields["pid"] ?: ""),
            "st" to (fields["st"] ?: ""),
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

        val apiUrl = "https://$host/get-video-url-v2.php".toHttpUrl().newBuilder()
            .encodedQuery(query)
            .build()
        val apiHeaders = embedHeaders.newBuilder()
            .set("Accept", "*/*")
            .set("X-Requested-With", "XMLHttpRequest")
            .build()

        val dto = client.get(apiUrl, apiHeaders).use { it.parseAs<VideoUrlDto>() }
        return dto.url ?: throw Exception(dto.error ?: "Could not resolve the video url")
    }

    private fun legacyVideoUrl(page: Document): String? {
        val script = page.selectFirst("script:containsData(jwplayer.key)")?.data() ?: return null
        return STREAM_REGEX.find(script.replace("\\/", "/"))?.value
    }

    private fun solvePow(challenge: String): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        for (n in 0 until POW_LIMIT) {
            val nonce = n.toString(16)
            digest.reset()
            if (digest.digest((challenge + nonce).toByteArray())[0] == 0.toByte()) return nonce
        }
        return null
    }

    private fun browserInfo() = BrowserInfo(
        sw = 412,
        sh = 869,
        aw = 412,
        ah = 869,
        cd = 24,
        pd = 24,
        tz = -(TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000),
        hc = 8,
        dm = 2,
        pl = "Linux armv8l",
        lang = "es-US",
        langs = "es-US,es",
        dpr = 1.75,
        ww = 412,
        wh = 730,
        touch = true,
        pdf = false,
        fonts = 0,
    )

    // ============================== Utilities =============================

    private fun Document.toAnimesPage(): AnimesPage = AnimesPage(
        select("a.group[href^=/ver/]").map(::animeFromElement),
        selectFirst("nav[data-slot=pagination] a[rel=next]") != null,
    )

    private fun Document.toAnimesPageNoPaging(): AnimesPage = AnimesPage(
        select("a.group[href^=/ver/]").map(::animeFromElement),
        false,
    )

    private fun animeFromElement(element: Element): SAnime = SAnime.create().apply {
        title = element.selectFirst("h3")!!.text()
        thumbnail_url = element.selectFirst("img")?.getImageUrl()
        setUrlWithoutDomain(element.absUrl("href"))
    }

    private fun Element.getImageUrl(): String? = when {
        isValidUrl("data-src") -> absUrl("data-src")
        isValidUrl("data-lazy-src") -> absUrl("data-lazy-src")
        isValidUrl("srcset") -> absUrl("srcset").substringBefore(" ")
        isValidUrl("src") -> absUrl("src")
        else -> ""
    }

    private fun Element.isValidUrl(attrName: String): Boolean {
        if (!hasAttr(attrName)) return false
        return !attr(attrName).contains("data:image/")
    }

    private fun String.decodeBase64(): String? =
        runCatching { String(Base64.decode(this, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()

    companion object {
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/156.0.0.0 Mobile Safari/537.36"
        private const val MIN_ELAPSED_MS = 1500L
        private const val POW_LIMIT = 10_000_000

        private val PV_FIELD_REGEX = Regex("""(vid|ct|pid|st)\s*:\s*"([^"]*)"""")
        private val SOLVER_VAR_REGEX = Regex("""var\s+(_\w+)\s*=\s*'([^']*)'""")
        private val SOLVER_PARAM_REGEX = Regex("""\b(sc|rid):(_\w+)""")
        private val CHALLENGE_ID_REGEX = Regex("""getElementById\('([^']+)'\)""")
        private val PART_INDEX_REGEX = Regex("""\b(p1|p2|p3|p4|ts)=e(\d+)""")
        private val PART_ATTR_REGEX = Regex("""\b(p1|p2|p3|p4|ts)=e\d+\.getAttribute\('([^']+)'\)""")
        private val STREAM_REGEX = Regex("""https?://[^"'\s<>]+?\.(?:mp4|m3u8)[^"'\s<>]*""")
    }
}
