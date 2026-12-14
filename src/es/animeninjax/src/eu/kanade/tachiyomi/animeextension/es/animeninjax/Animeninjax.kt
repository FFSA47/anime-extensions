package eu.kanade.tachiyomi.animeextension.es.animeninjax

import android.util.Base64
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import aniyomi.lib.doodextractor.DoodExtractor
import aniyomi.lib.filemoonextractor.FilemoonExtractor
import aniyomi.lib.megaextractor.MegaExtractor
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.mp4uploadextractor.Mp4uploadExtractor
import aniyomi.lib.universalextractor.UniversalExtractor
import aniyomi.lib.voeextractor.VoeExtractor
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

@Source
abstract class Animeninjax : DooPlay() {

    // ============================== Preferences ==============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        super.setupPreferenceScreen(screen)

        ListPreference(screen.context).apply {
            key = PREF_SERVER_KEY
            title = "Preferred server"
            entries = SERVER_NAMES.toTypedArray()
            entryValues = SERVER_NAMES.toTypedArray()
            setDefaultValue(PREF_SERVER_DEFAULT)
            summary = "%s"
            setOnPreferenceChangeListener { _, newValue ->
                preferences.edit().putString(key, newValue as String).commit()
            }
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = PREF_LANG_KEY
            title = "Preferred language"
            entries = PREF_LANG_ENTRIES.toTypedArray()
            entryValues = PREF_LANG_VALUES.toTypedArray()
            setDefaultValue(PREF_LANG_DEFAULT)
            summary = "%s"
            setOnPreferenceChangeListener { _, newValue ->
                preferences.edit().putString(key, newValue as String).commit()
            }
        }.also(screen::addPreference)
    }

    // ============================== Video List ==============================

    override fun videoListParse(response: okhttp3.Response): List<Video> {
        val document = response.asJsoup()

        val playerOption = document.selectFirst("li.dooplay_player_option")
            ?: return emptyList()

        val postId = playerOption.attr("data-post")
        val nume = playerOption.attr("data-nume")
        val type = playerOption.attr("data-type")

        val embedUrl = fetchEmbedUrl(postId, nume, type) ?: return emptyList()

        // Fetch del iframe de darkanimes (API legacy = síncrona)
        val iframeRequest = Request.Builder()
            .url(embedUrl)
            .headers(headers)
            .get()
            .build()

        val iframeDoc = client.newCall(iframeRequest).execute().asJsoup()

        val mspDataScript = iframeDoc.selectFirst("script#msp-data")?.data()
            ?: return emptyList()

        val mspJson = JSONObject(mspDataScript)
        val pk = mspJson.optString("pk", "")
        if (pk.isBlank()) return emptyList()

        val preferredLang = preferences.getString(PREF_LANG_KEY, PREF_LANG_DEFAULT)!!
        val videos = mutableListOf<Video>()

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

                val prefix = "$serverName ($langLabel) - "
                val serverVideos = extractVideos(realUrl, serverName.lowercase(), prefix)
                videos.addAll(serverVideos)
            }
        }

        return videos.distinctBy { it.videoUrl }
    }

    override fun videoFromElement(element: org.jsoup.nodes.Element): Video =
        throw UnsupportedOperationException()

    override fun videoListSelector(): String = throw UnsupportedOperationException()

    // ============================== Sorting ==============================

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

    // ============================== Helpers ==============================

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

    /**
     * Los extractores son suspend pero videoListParse es síncrono (API legacy).
     * runBlocking permite llamarlos desde un contexto no-suspend.
     */
    private fun extractVideos(url: String, serverName: String, prefix: String): List<Video> =
        runBlocking {
            when {
                "voe" in serverName -> voeExtractor.videosFromUrl(url, prefix)
                "filemoon" in serverName -> filemoonExtractor.videosFromUrl(url, prefix = prefix)
                "doodstream" in serverName -> doodExtractor.videosFromUrl(url, prefix)
                "mp4upload" in serverName -> mp4uploadExtractor.videosFromUrl(url, headers, prefix = prefix)
                "mega" in serverName -> megaExtractor.videosFromUrl(url, prefix)
                "mixdrop" in serverName -> mixDropExtractor.videosFromUrl(url, prefix = prefix)
                else -> universalExtractor.videosFromUrl(url, headers)
            }
        }

    // ============================== Extractors ==============================

    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val mp4uploadExtractor by lazy { Mp4uploadExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    companion object {
        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Voe"
        private val SERVER_NAMES = listOf(
            "Voe", "Mp4Upload", "FileMoon", "DoodStream",
            "MixDrop", "Mega",
        )

        private const val PREF_LANG_KEY = "preferred_language"
        private const val PREF_LANG_DEFAULT = "all"
        private val PREF_LANG_ENTRIES = listOf("Todos", "Audio Latino (LAT)", "Castellano (CAST)", "Subtitulado (JAP)")
        private val PREF_LANG_VALUES = listOf("all", "LAT", "ES", "SUB")

        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")
    }
}
