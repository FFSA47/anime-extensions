package eu.kanade.tachiyomi.animeextension.es.veohentai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import keiyoushi.utils.tryParse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@Source
abstract class VeoHentai : AniSource() {

    override val supportsLatest = true

    private val dateFormat = SimpleDateFormat("d MMM yyyy", Locale("es")).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    override suspend fun getPopularAnime(page: Int): AnimesPage = client.get("$baseUrl/explorar/?orden=vistas&pagina=$page", headers)
        .use { it.asJsoup().toAnimesPage() }

    override suspend fun getLatestUpdates(page: Int): AnimesPage = client.get("$baseUrl/explorar/?pagina=$page", headers)
        .use { it.asJsoup().toAnimesPage() }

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
            genre != null -> {
                val url = "$baseUrl/genero/$genre/?pagina=$page"
                client.get(url, headers).use { it.asJsoup().toAnimesPage() }
            }
            else -> getPopularAnime(page)
        }
    }

    override fun getFilterList(): AnimeFilterList = Filters.FILTER_LIST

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

override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
    val episodeUrl = "$baseUrl${episode.url}"
    val document = client.get(episodeUrl, headers).use { it.asJsoup() }

    val frame = document.selectFirst(".episode-player iframe")
        ?: document.select("iframe[src]").firstOrNull { it.absUrl("src").startsWith("http") }
    val playerPageUrl = frame?.absUrl("src")?.takeIf { it.isNotEmpty() && !it.startsWith("about") }
        ?: return emptyList()
    val playerHost = playerPageUrl.toHttpUrlOrNull()?.host ?: return emptyList()

    val playerHeaders = headers.newBuilder()
        .set("Referer", episodeUrl)
        .build()

    val docPlayer = client.get(playerPageUrl, playerHeaders).use { it.asJsoup() }
    val dataId = docPlayer.selectFirst("li[data-id]")?.attr("data-id") ?: return emptyList()
    
    val playerPhpUrl = if (dataId.startsWith("http")) dataId else "https://$playerHost$dataId"
    val dataIdUrl = playerPhpUrl.toHttpUrlOrNull() ?: return emptyList()

    // Subtítulos: vienen en base64 en el parámetro "s"
    val subs = dataIdUrl.queryParameter("s")?.decodeBase64()
        ?.takeIf { it.startsWith("http") }
        ?.let { listOf(Track(it, "Español")) }
        ?: emptyList()

    // Fetch del JSON con las fuentes de video
    val jsonResponse = client.get(playerPhpUrl, playerHeaders).use { it.body.string() }
    
    // Intentar parsear como JSON primero
    val videos = try {
        val json = jsonResponse.parseAs<JsonObject>()
        val sources = json["sources"]?.jsonArray ?: return@try emptyList()
        
        sources.mapNotNull { source ->
            val sourceObj = source.jsonObject
            val file = sourceObj["file"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val label = sourceObj["label"]?.jsonPrimitive?.contentOrNull ?: ""
            
            if (!file.startsWith("http")) return@mapNotNull null
            
            Video(
                videoUrl = file,
                videoTitle = "VeoHentai${if (label.isNotEmpty()) ":$label" else ""}",
                headers = headers.newBuilder().set("Referer", "https://$playerHost/").build(),
                subtitleTracks = subs,
            )
        }
    } catch (_: Exception) {
        // Si no es JSON, intentar buscar en HTML (fallback)
        val docServer = Jsoup.parse(jsonResponse, playerPhpUrl)
        val scriptPlayer = docServer.selectFirst("script:containsData(jwplayer.key)")?.data()
            ?: return@let emptyList()
        
        scriptPlayer.substringAfter("sources:").substringBefore("]").getItems().mapNotNull {
            val file = it.substringAfter("file\": \"").substringAfter("file: \"").substringBefore("\"")
            if (!file.startsWith("http")) return@mapNotNull null
            
            val type = when {
                ".m3u" in file -> "HLS"
                ".mp4" in file -> "MP4"
                else -> ""
            }
            
            Video(
                videoUrl = file,
                videoTitle = "VeoHentai:$type",
                headers = headers.newBuilder().set("Referer", "https://$playerHost/").build(),
                subtitleTracks = subs,
            )
        }
    }

    if (videos.isEmpty()) return emptyList()

    return listOf(
        Hoster(
            hosterUrl = episode.url,
            hosterName = "VeoHentai",
            videoList = videos,
        ),
    )
}

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty()

    private fun Document.toAnimesPage(): AnimesPage = AnimesPage(
        select("a.group[href^=/ver/]").map(::animeFromElement),
        selectFirst("nav[data-slot=pagination] a[rel=next]") != null,
    )

    private fun Document.toAnimesPageNoPaging(): AnimesPage = AnimesPage(
        select("a.group[href^=/ver/]").map(::animeFromElement),
        false,
    )

    private fun animeFromElement(element: Element): SAnime = SAnime.create().apply {
        title = element.selectFirst("h3")?.text() ?: ""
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

    private fun String.decodeBase64(): String? = runCatching { String(Base64.decode(this, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()

    companion object {
        private val STREAM_REGEX = Regex("""https?://[^"'\s<>]+?\.(?:mp4|m3u8)[^"'\s<>]*""")
    }
}
