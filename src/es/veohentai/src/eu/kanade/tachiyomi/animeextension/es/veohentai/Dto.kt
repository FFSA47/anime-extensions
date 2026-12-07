package eu.kanade.tachiyomi.animeextension.es.veohentai

import kotlinx.serialization.Serializable

@Serializable
internal class VideoUrlDto(
    val url: String? = null,
    val error: String? = null,
)

@Serializable
internal class PlayerFingerprint(
    val t: Long,
    val mm: List<List<Int>>,
    val tm: List<List<Int>>,
    val cl: List<List<Int>>,
    val kp: List<Int>,
    val sc: List<List<Int>>,
    val i: Int,
    val mc: Int,
    val tc: Int,
    val cc: Int,
    val kc: Int,
    val b: BrowserInfo,
)

@Serializable
internal class BrowserInfo(
    val sw: Int,
    val sh: Int,
    val aw: Int,
    val ah: Int,
    val cd: Int,
    val pd: Int,
    val tz: Int,
    val hc: Int,
    val dm: Int,
    val pl: String,
    val lang: String,
    val langs: String,
    val dpr: Double,
    val ww: Int,
    val wh: Int,
    val touch: Boolean,
    val pdf: Boolean,
    val fonts: Int,
)
