package eu.kanade.tachiyomi.animeextension.es.animeninjax

import android.util.Base64
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import aniyomi.lib.doodextractor.DoodExtractor
import aniyomi.lib.filemoonextractor.FilemoonExtractor
import aniyomi.lib.megaextractor.MegaExtractor
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.mp4uploadextractor.Mp4uploadExtractor
import aniyomi.lib.streamtapeextractor.StreamTapeExtractor
import aniyomi.lib.streamwishextractor.StreamWishExtractor
import aniyomi.lib.uqloadextractor.UqloadExtractor
import aniyomi.lib.universalextractor.UniversalExtractor
import aniyomi.lib.vidhideextractor.VidHideExtractor
import aniyomi.lib.voeextractor.VoeExtractor
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.utils.parallelCatchingFlatMapBlocking
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.nodes.Element

@Source
abstract class Animeninjax : DooPlay() {

    // ============================== Popular ===============================

    override fun popularAnimeRequest(page: Int) = GET(
        if (page == 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/",
        headers,
    )

    override fun popularAnimeSelector() = "div#archive-content article.item"

    override fun popularAnimeFromElement(element: Element) = SAnime.create().apply {
        val link = element.selectFirst("div.poster a") ?: element.selectFirst("a")!!
        setUrlWithoutDomain(link.absUrl("href"))
        title = element.selectFirst("div.poster img")?.attr("alt")
            ?: element.selectFirst("div.data h3 a")?.text()
            ?: element.selectFirst("div.data h3")?.text().orEmpty()
        thumbnail_url = element.selectFirst("div.poster img")?.getImageUrl()
    }

    override fun popularAnimeNextPageSelector() = "div.pagination a.arrow_pag, div.resppages a"

    // =============================== Latest ===============================

    override val latestUpdatesPath = "ver"

    override fun latestUpdatesRequest(page: Int) = GET(
        if (page == 1) "$baseUrl/ver/" else "$baseUrl/ver/page/$page/",
        headers,
    )

    override fun latestUpdatesSelector() = "div#archive-content article.item"

    override fun latestUpdatesFromElement(element: Element) = SAnime.create().apply {
        val episodeUrl = element.selectFirst("div.poster a")!!.absUrl("href")
        val episodeSlug = episodeUrl.toHttpUrlOrNull()?.pathSegments?.lastOrNull().orEmpty()
        val animeSlug = episodeSlug
            .replace(Regex("""-episodio-\d+$"""), "")
            .replace(Regex("""-s\d+$"""), "")
        setUrlWithoutDomain("/anime/$animeSlug/")
        title = element.selectFirst("div.data h3")!!.text()
        thumbnail_url = element.selectFirst("div.poster img")?.getImageUrl()
    }

    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        fetchGenresList()
        val animes = document.select(latestUpdatesSelector())
            .map(::latestUpdatesFromElement)
            .distinctBy { it.url }
        val hasNextPage = document.selectFirst(latestUpdatesNextPageSelector()) != null
        return AnimesPage(animes, hasNextPage)
    }

    // =============================== Search ===============================

    override fun searchAnimeRequest(page: Int, query: String, filters: eu.kanade.tachiyomi.animesource.model.AnimeFilterList): okhttp3.Request {
        if (query.isNotBlank()) {
            val url = buildString {
                append(baseUrl)
                if (page > 1) append("/page/$page")
                append("/?s=$query")
            }
            return GET(url, headers)
        }
        return super.searchAnimeRequest(page, query, filters)
    }

    // ============================== Episodes ==============================

    override val episodeMovieText = "Película"
    override val episodeSeasonPrefix = "Temporada"
    override val episodeNumberRegex by lazy { Regex("""(\d+)$""") }

    // ============================ Anime Details ===========================

    override fun org.jsoup.nodes.Document.getDescription(): String =
        select("$additionalInfoSelector div.wp-content p")
            .eachText()
            .joinToString("\n")

    override val additionalInfoItems = listOf("Título original", "Temporadas", "Episodios")

    // ============================ Video Links =============================

    override fun videoListParse(response: Response): List<Video> {
        val document = response.asJsoup()

        val playerOption = document.selectFirst("li.dooplay_player_option")
            ?: return emptyList()

        val postId = playerOption.attr("data-post")
        val nume = playerOption.attr("data-nume")
        val type = playerOption.attr("data-type")

        val embedUrl = fetchEmbedUrl(postId, nume, type) ?: return emptyList()
        val iframeDoc = client.newCall(GET(embedUrl, headers)).execute().use { it.asJsoup() }

        val mspDataScript = iframeDoc.selectFirst("script#msp-data")?.data()
            ?: return emptyList()

        val mspJson = JSONObject(mspDataScript)
        val pk = mspJson.optString("pk", "")
        if (pk.isBlank()) return emptyList()

        val preferredLang = preferences.getString(PREF_LANG_KEY, PREF_LANG_DEFAULT)!!
        val servers = mutableListOf<Triple<String, String, String>>()

        val langs = mspJson.optJSONArray("langs") ?: return emptyList()

        for (i in 0 until langs.length()) {
            val lang = langs.getJSONObject(i)
            val langCode = lang.optString("code", "")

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

                servers.add(Triple(realUrl, serverName, langLabel))
            }
        }

        return servers.parallelCatchingFlatMapBlocking { (url, serverName, langLabel) ->
            extractVideos(url, serverName, langLabel)
        }.distinctBy { it.videoUrl }
    }

    // ============================== Extractors ============================

    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val streamTapeExtractor by lazy { StreamTapeExtractor(client) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val uqloadExtractor by lazy { UqloadExtractor(client) }
    private val mp4uploadExtractor by lazy { Mp4uploadExtractor(client) }
    private val vidHideExtractor by lazy { VidHideExtractor(client, headers) }
    private val streamWishExtractor by lazy { StreamWishExtractor(client, headers) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    private fun extractVideos(url: String, serverName: String, langLabel: String): List<Video> {
        val prefix = "$serverName ($langLabel) - "
        val family = serverFamily(serverName, url)
        return when (family) {
            "filemoon" -> filemoonExtractor.videosFromUrl(url, prefix, headers)
            "doodstream" -> doodExtractor.videosFromUrl(url, prefix, false)
            "voe" -> voeExtractor.videosFromUrl(url, prefix)
            "streamtape" -> streamTapeExtractor.videosFromUrl(url, prefix)
            "mixdrop" -> listOfNotNull(mixDropExtractor.videoFromUrl(url, prefix = prefix))
            "uqload" -> uqloadExtractor.videosFromUrl(url, prefix = prefix)
            "mp4upload" -> mp4uploadExtractor.videosFromUrl(url, headers, prefix = prefix)
            "vidhide" -> vidHideExtractor.videosFromUrl(url) { "$prefix$it" }
            "streamwish" -> streamWishExtractor.videosFromUrl(url, videoNameGen = { "$prefix$it" })
            "mega" -> megaExtractor.videosFromUrl(url, prefix)
            else -> universalExtractor.videosFromUrl(url, headers)
        }
    }

    private fun serverFamily(serverName: String, url: String): String? {
        val name = serverName.lowercase()
        val host = runCatching { url.toHttpUrl().host.lowercase().removePrefix("www.") }.getOrDefault("")
        return SERVER_CONVENTIONS.firstOrNull { (_, tokens) ->
            tokens.any { it in name || it in host }
        }?.first
    }

    private fun fetchEmbedUrl(postId: String, nume: String, type: String): String? {
        val formBody = FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", postId)
            .add("nume", nume)
            .add("type", type)
            .build()

        return runCatching {
            client.newCall(POST("$baseUrl/wp-admin/admin-ajax.php", headers, formBody))
                .execute()
                .use { resp ->
                    val json = JSONObject(resp.body.string())
                    json.optString("embed_url", "").takeIf { it.isNotEmpty() }
                }
        }.getOrNull()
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

    override fun videoListSelector(): String = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()

    // ============================== Sorting ===============================

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(prefQualityKey, prefQualityDefault)!!
        val server = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
        return sortedWith(
            compareBy<Video>(
                { it.videoTitle.lowercase().contains(server.lowercase()) },
                { it.videoTitle.contains(quality) },
                { RESOLUTION_REGEX.find(it.videoTitle)?.groupValues?.get(1)?.toIntOrNull() ?: 0 },
            ),
        ).reversed()
    }

    // ============================== Filters ===============================

    override fun genresListRequest() = GET("$baseUrl/anime/", headers)
    override fun genresListSelector() = "nav.genres ul.genres li a"

    override fun genresListParse(document: org.jsoup.nodes.Document): FilterItems {
        val items = document.select(genresListSelector()).map {
            val name = it.ownText().trim()
            val value = it.attr("href")
                .substringAfter("$baseUrl/")
                .removeSuffix("/")
            Pair(name, value)
        }.toTypedArray()
        return if (items.isEmpty()) items
        else arrayOf(Pair(selectFilterText, "")) + items
    }

    // ============================== Settings ==============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        super.setupPreferenceScreen(screen)

        ListPreference(screen.context).apply {
            key = PREF_SERVER_KEY
            title = "Preferred server"
            entries = SERVER_NAMES
            entryValues = SERVER_NAMES
            setDefaultValue(PREF_SERVER_DEFAULT)
            summary = "%s"
            setOnPreferenceChangeListener { _, newValue ->
                preferences.edit().putString(key, newValue as String).commit()
            }
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = PREF_LANG_KEY
            title = "Preferred language"
            entries = PREF_LANG_ENTRIES
            entryValues = PREF_LANG_VALUES
            setDefaultValue(PREF_LANG_DEFAULT)
            summary = "%s"
            setOnPreferenceChangeListener { _, newValue ->
                preferences.edit().putString(key, newValue as String).commit()
            }
        }.also(screen::addPreference)
    }

    // ============================= Utilities ==============================

    override fun String.toDate() = 0L

    override val prefQualityValues = arrayOf("360p", "480p", "720p", "1080p")
    override val prefQualityEntries = prefQualityValues

    companion object {
        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Voe"
        private val SERVER_NAMES = arrayOf(
            "Voe", "FileMoon", "DoodStream", "Mp4Upload", "MixDrop",
            "Mega", "SaveFiles", "StreamTape", "Uqload", "VidHide", "StreamWish",
        )

        private const val PREF_LANG_KEY = "preferred_language"
        private const val PREF_LANG_DEFAULT = "all"
        private val PREF_LANG_ENTRIES = arrayOf("Todos", "Audio Latino (LAT)", "Castellano (CAST)", "Subtitulado (JAP)")
        private val PREF_LANG_VALUES = arrayOf("all", "LAT", "ES", "SUB")

        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")

        // Mapeo de nombres de servidor y dominios a familias de extractores.
        // Basado en las convenciones de AnimeOnlineNinja + dominios conocidos
        // del multiserver-pro de darkanimes.
        private val SERVER_CONVENTIONS = listOf(
            "filemoon" to listOf(
                "filemoon", "moonplayer", "moviesm4u", "files.im",
                "savefiles", "byse", "Byseraguci",
            ),
            "doodstream" to listOf(
                "doodstream", "dood.", "ds2play", "doods.", "ds2video",
                "dooood", "d000d", "d0000d",
            ),
            "voe" to listOf(
                "voe", "voesx", "tubelessceliolymph", "simpulumlamerop",
                "urochsunloath", "nathanfromsubject", "metagnathtuggers",
                "donaldlineelse", "Juliaeachsomeone",
            ),
            "streamtape" to listOf("streamtape", "stp", "stape", "shavetape"),
            "mixdrop" to listOf("mixdrop"),
            "uqload" to listOf("uqload"),
            "mp4upload" to listOf("mp4upload"),
            "vidhide" to listOf(
                "ahvsh", "streamhide", "guccihide", "streamvid", "vidhide",
                "kinoger", "smoothpre", "dhtpre", "peytonepre", "earnvids", "ryderjet",
            ),
            "streamwish" to listOf(
                "wishembed", "streamwish", "strwish", "wish", "kswplayer",
                "swhoi", "multimovies", "neko-stream", "swdyu", "iplayerhls", "streamgg",
            ),
            "mega" to listOf("mega.nz", "mega.co.nz", "mega"),
        )
    }
}
