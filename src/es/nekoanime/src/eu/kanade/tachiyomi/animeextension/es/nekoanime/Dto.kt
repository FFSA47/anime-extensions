package eu.kanade.tachiyomi.animeextension.es.nekoanime

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray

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

// Wrapper para el array de servidores: cada servidor es [src, label, srvid]
typealias ServerEntry = JsonArray
