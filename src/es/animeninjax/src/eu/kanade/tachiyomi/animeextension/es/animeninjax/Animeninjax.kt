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
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.utils.useAsJsoup
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.utils.useAsJsoup
import keiyoushi.annotation.Source
import keiyoushi.utils.parallelCatchingFlatMapBlocking
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class Animeninjax : DooPlay() {

    // ============================== Popular ===============================

    override fun popularAnimeRequest(page: Int) = GET(
        if (page == 1) "$baseUrl/anime/" else "$baseUrl/anime/page/$page/",
        headers,
    )

    override fun popularAnimeSelector() = "div#archive-content article.item.tvshows"

    override fun popularAnimeNextPageSelector() = "div.pagination a.arrow_pag, div.resppages a"

    override fun popularAnimeFromElement(element: Element): SAnime = SAnime.create().apply {
        val link = element.selectFirst("div.poster a") ?: element.selectFirst("a")!!
        setUrlWithoutDomain(link.absUrl("href"))
        title = element.selectFirst("div.poster img")?.attr("alt")
            ?: element.selectFirst("div.data h3 a")?.text()
            ?: element.selectFirst("div.data h3")?.text().orEmpty()
        thumbnail_url = element.selectFirst("div.poster img")?.getImageUrl()
    }

    // =============================== Latest ===============================

    override val latestUpdatesPath = "ver"

    override fun latestUpdatesRequest(page: Int) = GET(
        if (page == 1) "$baseUrl/ver/" else "$baseUrl/ver/page/$page/",
        headers,
    )

    override fun latestUpdatesSelector() = "div#archive-content article.item"

    override fun latestUpdatesFromElement(element: Element): SAnime = SAnime.create().apply {
        val episodeLink = element.selectFirst("div.poster a")!!.absUrl("href")
        val slug = episodeLink.substringAfterLast("/").removeSuffix("/")
            .replace(Regex("""-episodio-\d+$"""), "")
            .replace(Regex("""-s\d+$"""), "")
            .replace(Regex("""-\d+$"""), "")
        setUrlWithoutDomain("/anime/$slug/")
        title = element.selectFirst("div.data h3")!!.text()
        thumbnail_url = element.selectFirst("div.poster img")?.getImageUrl()
    }

    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(latestUpdatesSelector())
            .map(::latestUpdatesFromElement)
            .distinctBy { it.url }
        val hasNextPage = document.selectFirst(latestUpdatesNextPageSelector()) != null
        return AnimesPage(animes, hasNextPage)
    }

    // =============================== Search ===============================

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        if (query.isNotBlank()) {
            return GET("$baseUrl/page/$page/?s=$query", headers)
        }
        return super.searchAnimeRequest(page, query, filters)
    }

    // ============================== Episodes ==============================

    override val episodeMovieText = "Película"
    override val episodeSeasonPrefix = "Temporada"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val doc = getRealAnimeDoc(response.asJsoup())
        val seasonList = doc.select(seasonListSelector)
        return if (seasonList.isEmpty()) {
            listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(doc.location())
                    episode_number = 1F
                    name = episodeMovieText
                },
            )
        } else {
            seasonList.reversed().flatMap { seasonElement ->
                getSeasonEpisodes(seasonElement).reversed()
            }
        }
    }

    // ============================ Video Links =============================

override fun videoListParse(response: Response): List<Video> {
    val document = response.useAsJsoup()
    val players = document.select("ul#playeroptionsul li")
    return players.parallelCatchingFlatMapBlocking { player ->
        val name = player.selectFirst("span.title")!!.text()
        val url = getPlayerUrl(player)
        extractVideos(url, name)
    }.distinctBy { it.videoUrl }
}
     private suspend fun extractVideos(url: String, lang: String): List<Video> {
        val matched = conventions.firstOrNull { (_, names) -> 
            names.any { it.lowercase() in url.lowercase() || it.lowercase() in lang.lowercase() } 
        }?.first

        return when (matched) {
            "saidochesto", "darkanimes", "multiserver" -> extractFromMulti(url)
            "filemoon" -> filemoonExtractor.videosFromUrl(url, "$lang Filemoon:", headers)
            "doodstream" -> doodExtractor.videosFromUrl(url, "$lang DoodStream", false)
            "streamtape" -> streamTapeExtractor.videosFromUrl(url, "$lang StreamTape")
            // videoFromUrl devuelve Video?, listOfNotNull lo convierte a List<Video>
            "mixdrop" -> listOfNotNull(mixDropExtractor.videoFromUrl(url, prefix = "$lang "))
            "uqload" -> uqloadExtractor.videosFromUrl(url, prefix = lang)
            "wolfstream" -> {
                val jsData = client.newCall(GET(url, headers)).awaitSuccess()
                    .useAsJsoup()
                    .selectFirst("script:containsData(sources)")
                    ?.data()
                if (jsData != null) {
                    val videoUrl = jsData.substringAfter("{file:\"").substringBefore("\"")
                    listOf(Video(videoUrl = videoUrl, videoTitle = "$lang WolfStream", headers = headers))
                } else {
                    emptyList()
                }
            }
            "mp4upload" -> mp4uploadExtractor.videosFromUrl(url, headers, prefix = "$lang ")
            "vidhide" -> vidHideExtractor.videosFromUrl(url) { "$lang - VidHide:$it" }
            "streamwish" -> streamWishExtractor.videosFromUrl(url, videoNameGen = { "$lang StreamWish:$it" })
            "voe" -> voeExtractor.videosFromUrl(url, "$lang Voe:")
            "mega" -> megaExtractor.videosFromUrl(url, "$lang Mega:")
            // UniversalExtractor como fallback, o emptyList() si no lo tienes declarado
            else -> universalExtractor.videosFromUrl(url, headers)
        }
    }
     
    private val conventions = listOf(
        "darkanimes" to listOf("darkanimes", "multiserver"),
        "filemoon" to listOf("filemoon", "moonplayer", "moviesm4u", "files.im", "byse"),
        "doodstream" to listOf("doodstream", "dood.", "ds2play", "doods.", "ds2video", "dooood", "d000d", "d0000d"),
        "streamtape" to listOf("streamtape", "stp", "stape", "shavetape"),
        "mixdrop" to listOf("mixdrop"),
        "uqload" to listOf("uqload"),
        "mp4upload" to listOf("mp4upload"),
        "vidhide" to listOf("ahvsh", "streamhide", "guccihide", "streamvid", "vidhide", "kinoger", "smoothpre", "dhtpre", "peytonepre", "earnvids", "ryderjet"),
        "streamwish" to listOf("wishembed", "streamwish", "strwish", "wish", "kswplayer", "swhoi", "multimovies", "neko-stream", "swdyu", "iplayerhls", "streamgg"),
        "voe" to listOf("voe", "voesx", "tubelessceliolymph", "simpulumlamerop", "urochsunloath", "nathanfromsubject", "metagnathtuggers", "donaldlineelse"),
        "mega" to listOf("mega.nz", "mega.co.nz"),
    )

    // ============================ Multiserver =============================

    private suspend fun extractFromMulti(url: String): List<Video> {
        val document = client.newCall(GET(url, headers)).awaitSuccess().asJsoup()

        val mspDataScript = document.selectFirst("script#msp-data")?.data()
            ?: return emptyList()

        val mspJson = JSONObject(mspDataScript)
        val pk = mspJson.optString("pk", "")
        if (pk.isBlank()) return emptyList()

        val prefLang = preferences.getString(PREF_LANG_KEY, PREF_LANG_DEFAULT)!!
        val videos = mutableListOf<Video>()

        val langs = mspJson.optJSONArray("langs") ?: return emptyList()

        for (i in 0 until langs.length()) {
            val lang = langs.getJSONObject(i)
            val langCode = lang.optString("code", "")

            if (prefLang.isNotBlank() && langCode != prefLang) continue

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

                val prefix = "$serverName ($langLabel)"
                videos.addAll(extractVideos(realUrl, prefix))
            }
        }

        return videos.distinctBy { it.videoUrl }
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

    private suspend fun getPlayerUrl(player: Element): String {
        val type = player.attr("data-type")
        val id = player.attr("data-post")
        val num = player.attr("data-nume")
        return client.newCall(GET("$baseUrl/wp-json/dooplayer/v1/post/$id?type=$type&source=$num", headers))
            .awaitSuccess()
            .use { response ->
                response.body.string()
                    .substringAfter("\"embed_url\":\"")
                    .substringBefore("\",")
                    .replace("\\", "")
            }
    }

    // =========================== Anime Details ============================

    override fun Document.getDescription(): String = select("$additionalInfoSelector div.wp-content p")
        .eachText()
        .joinToString("\n")

    override fun Element.getImageUrl(): String? = listOf(
        attr("abs:data-src"),
        attr("abs:data-lazy-src"),
        attr("abs:srcset").substringBefore(" "),
        attr("abs:src"),
    ).firstOrNull { it.isNotEmpty() && !it.startsWith("data:") }

    override val additionalInfoItems = listOf("Título original", "Temporadas", "Episodios")

    // ============================== Filters ===============================

    override val fetchGenres = false

    // ============================== Settings ==============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        super.setupPreferenceScreen(screen)

        ListPreference(screen.context).apply {
            key = PREF_SERVER_KEY
            title = "Preferred server"
            entries = SERVER_LIST
            entryValues = SERVER_LIST
            setDefaultValue(PREF_SERVER_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = PREF_LANG_KEY
            title = "Preferred language"
            entries = PREF_LANG_ENTRIES
            entryValues = PREF_LANG_VALUES
            setDefaultValue(PREF_LANG_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)
    }

    // ============================= Utilities ==============================

    override fun String.toDate() = 0L

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(prefQualityKey, prefQualityDefault)!!
        val lang = preferences.getString(PREF_LANG_KEY, PREF_LANG_DEFAULT)!!
        val server = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
        return sortedWith(
            compareBy(
                { it.videoTitle.contains(lang) },
                { it.videoTitle.contains(server, true) },
                { it.videoTitle.contains(quality) },
            ),
        ).reversed()
    }

    override val prefQualityValues = arrayOf("480p", "720p", "1080p")
    override val prefQualityEntries = prefQualityValues

    companion object {
        private const val PREF_LANG_KEY = "preferred_lang"
        private const val PREF_LANG_DEFAULT = ""
        private val PREF_LANG_ENTRIES = arrayOf("All", "Latino (LAT)", "Castellano (CAST)", "Subtitulado (JAP)")
        private val PREF_LANG_VALUES = arrayOf("", "LAT", "ES", "SUB")

        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Voe"
        private val SERVER_LIST = arrayOf(
            "Voe", "FileMoon", "DoodStream", "Mp4Upload", "MixDrop",
            "Mega", "StreamTape", "VidHide", "StreamWish", "Uqload",
        )
    }

    // ============================== Extractors ============================

    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val streamTapeExtractor by lazy { StreamTapeExtractor(client) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val uqloadExtractor by lazy { UqloadExtractor(client) }
    private val vidHideExtractor by lazy { VidHideExtractor(client, headers) }
    private val streamWishExtractor by lazy { StreamWishExtractor(client, headers) }
    private val mp4uploadExtractor by lazy { Mp4uploadExtractor(client) }
    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val universalExtractor by lazy { UniversalExtractor(client) }
}
