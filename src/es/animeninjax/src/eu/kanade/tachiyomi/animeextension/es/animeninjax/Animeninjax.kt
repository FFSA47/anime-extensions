package eu.kanade.tachiyomi.animeextension.es.animeninjax

import android.util.Base64
import androidx.preference.PreferenceScreen
import aniyomi.lib.doodextractor.DoodExtractor
import aniyomi.lib.filemoonextractor.FilemoonExtractor
import aniyomi.lib.megaextractor.MegaExtractor
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.mp4uploadextractor.Mp4uploadExtractor
import aniyomi.lib.universalextractor.UniversalExtractor
import aniyomi.lib.voeextractor.VoeExtractor
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.utils.addListPreference
import keiyoushi.utils.getPreferencesLazy
import okhttp3.FormBody
import org.json.JSONObject

@Source
abstract class Animeninjax :
    DooPlay(),
    ConfigurableAnimeSource {

    private val preferences by getPreferencesLazy()

    // ============================== Extractors ==============================

    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val mp4uploadExtractor by lazy { Mp4uploadExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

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

        return runCatching {
            client.post("$baseUrl/wp-admin/admin-ajax.php", formBody).use { response ->
                val json = JSONObject(response.body.string())
                json.optString("embed_url", "").takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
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
        super.setupPreferenceScreen(screen)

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
        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "Voe"
        private val SERVER_NAMES = listOf(
            "Voe", "Mp4Upload", "FileMoon", "DoodStream",
            "MixDrop", "Mega", "SaveFiles",
        )

        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080"
        private val PREF_QUALITY_ENTRIES = listOf("1080p", "720p", "480p", "360p")
        private val PREF_QUALITY_VALUES = listOf("1080", "720", "480", "360")

        private const val PREF_LANG_KEY = "preferred_language"
        private const val PREF_LANG_DEFAULT = "all"
        private val PREF_LANG_ENTRIES = listOf("Todos", "Audio Latino (LAT)", "Castellano (CAST)", "Subtitulado (JAP)")
        private val PREF_LANG_VALUES = listOf("all", "LAT", "ES", "SUB")

        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")
    }
}
