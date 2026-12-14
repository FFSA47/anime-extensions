package eu.kanade.tachiyomi.animeextension.es.nekoanime

import kotlinx.serialization.Serializable

@Serializable
class FirstResponse(
    val servers: String,
    val randomApiKey: String,
    val episodes: String,
    val data: DataInfo,
)

@Serializable
class DataInfo(
    val source: String,
    val title: String,
    val type: String,
)

@Serializable
class VideoResponse(
    val local: Boolean = false,
    val server: String = "",
    val slash: String = "",
    val type: String = "",
    val id: String = "",
    val numbercod: String = "",
    val session: String = "",
    val hls: Boolean = false,
)

@Serializable
class HosterInternal(
    val episodeUrl: String,
    val src: String,
    val srvid: String,
    val nekocode: String,
)
