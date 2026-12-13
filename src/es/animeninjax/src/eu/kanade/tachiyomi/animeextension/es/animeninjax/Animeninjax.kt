package eu.kanade.tachiyomi.animeextension.es.animeninjax

import android.util.Base64
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.utils.parseAs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import org.json.JSONArray
import org.json.JSONObject

@Source
abstract class Animeninjax : DooPlay() {

    override val supportsLatest = true

    // --- Hosters ---

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val doc = client.get("$baseUrl${episode.url}", headers).use { it.asJsoup() }

        val playerOption = doc.selectFirst("li.dooplay_player_option")
            ?: return emptyList()

        val postId = playerOption.attr("data-post")
        val nume = playerOption.attr("data-nume")
        val type = playerOption.attr("data-type")

        // Petición AJAX a DooPlay para obtener el iframe URL
        val ajaxBody = FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", postId)
            .add("nume", nume)
            .add("type", type)
            .build()

        val embedUrl = client.post("$baseUrl/wp-admin/admin-ajax.php", ajaxBody, headers)
            .use { response ->
                val json = response.parseAs<JsonObject>()
                json["embed_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }

        if (embedUrl.isBlank()) return emptyList()

        // Fetch del iframe de darkanimes
        val iframeDoc = client.get(embedUrl, headers).use { it.asJsoup() }

        // Extraer el JSON del script msp-data
        val mspDataScript = iframeDoc.selectFirst("script#msp-data")?.data()
            ?: return emptyList()

        val mspJson = JSONObject(mspDataScript)
        val pk = mspJson.optString("pk", "")
        if (pk.isBlank()) return emptyList()

        val hosters = mutableListOf<Hoster>()
        val langs = mspJson.optJSONArray("langs") ?: return emptyList()

        for (i in 0 until langs.length()) {
            val lang = langs.getJSONObject(i)
            val langName = lang.optString("name", "")
            val items = lang.optJSONArray("items") ?: continue

            for (j in 0 until items.length()) {
                val server = items.getJSONObject(j)
                val serverName = server.optString("name", "Server")
                val encodedUrl = server.optString("url", "")
                if (encodedUrl.isBlank()) continue

                val realUrl = decodeUrl(encodedUrl, pk)
                if (realUrl.isBlank()) continue

                hosters.add(
                    Hoster(
                        hosterUrl = realUrl,
                        hosterName = "$serverName ($langName)",
                        internalData = serverName.lowercase(),
                    ),
                )
            }
        }

        return hosters
    }

    // --- Videos ---

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        val serverName = hoster.internalData.orEmpty()

        return when {
            "voe" in serverName -> voeExtractor.videosFromUrl(url, headers)
            "filemoon" in serverName -> filemoonExtractor.videosFromUrl(url, headers = headers)
            "doodstream" in serverName -> doodExtractor.videosFromUrl(url, headers)
            "mp4upload" in serverName -> mp4UploadExtractor.videoFromUrl(url, headers)
            "mega" in serverName -> megaExtractor.videosFromUrl(url, headers)
            "mixdrop" in serverName -> mixdropExtractor.videosFromUrl(url, headers)
            else -> universalExtractor.videosFromUrl(url, headers)
        }.distinctBy { it.videoUrl }
    }

    // --- Decodificación XOR + Base64 ---

    private fun decodeUrl(encoded: String, pk: String): String {
        return try {
            val bin = Base64.decode(encoded, Base64.DEFAULT)
            val out = StringBuilder()
            for (i in bin.indices) {
                val xorByte = bin[i].toInt() xor pk[i % pk.length].code
                out.append(xorByte.toChar())
            }
            out.toString()
        } catch (_: Exception) {
            ""
        }
    }

    // --- Extractores ---

    private val voeExtractor by lazy { VoeExtractor(client) }
    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val doodExtractor by lazy { DoodExtractor(client) }
    private val mp4UploadExtractor by lazy { Mp4UploadExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client) }
    private val mixdropExtractor by lazy { MixDropExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }
}
