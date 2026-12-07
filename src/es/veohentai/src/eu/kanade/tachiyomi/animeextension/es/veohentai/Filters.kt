package eu.kanade.tachiyomi.animeextension.es.veohentai

import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import keiyoushi.utils.firstInstanceOrNull

object Filters {

    val FILTER_LIST: AnimeFilterList
        get() = AnimeFilterList(
            AnimeFilter.Header("La búsqueda por texto ignora el filtro"),
            GenreFilter(),
        )

    fun genreSlug(filters: AnimeFilterList): String? = filters.firstInstanceOrNull<GenreFilter>()
        ?.toUriPart()
        ?.takeIf { it.isNotEmpty() }

    private class GenreFilter :
        UriPartFilter(
            "Género",
            arrayOf(
                Pair("<Seleccionar>", ""),
                Pair("Tetonas", "tetonas"),
                Pair("Escolares", "hentai-escolares"),
                Pair("Virgenes", "virgenes"),
                Pair("Violacion", "violacion"),
                Pair("Romance", "romance"),
                Pair("Anal", "anal"),
                Pair("Harem", "harem"),
                Pair("Corridas", "corridas"),
                Pair("Oral", "oral"),
                Pair("Sin Censura", "hentai-sin-censura"),
                Pair("Censurado", "censurado"),
                Pair("Orgias", "orgias"),
                Pair("Ahegao", "ahegao"),
                Pair("Milfs", "milfs"),
                Pair("Ninfomania", "ninfomania"),
                Pair("Incesto", "incesto"),
                Pair("Lolicon", "lolicon"),
                Pair("Yuri", "yuri"),
                Pair("Juegos Sexuales", "juegos-sexuales"),
                Pair("Hardcore", "hardcore"),
                Pair("Bondage", "bondage"),
                Pair("Netorare", "netorare"),
                Pair("Vanilla", "vanilla"),
                Pair("Fantasia", "fantasia"),
                Pair("Tentaculos", "tentaculos"),
                Pair("Maids", "maids"),
                Pair("Teacher", "teacher"),
                Pair("Casadas", "casadas"),
                Pair("Enfermeras", "enfermeras"),
                Pair("Ecchi", "ecchi"),
                Pair("Futanari", "futanari"),
                Pair("Masturbación", "masturbacion"),
                Pair("Chikan", "chikan"),
                Pair("Gore", "gore"),
                Pair("Succubus", "succubus"),
                Pair("Yaoi", "yaoi"),
                Pair("Shota", "shota"),
                Pair("Softcore", "softcore"),
                Pair("Josei", "josei"),
                Pair("Ninjas", "ninjas"),
                Pair("Manga", "manga"),
                Pair("3D", "3d"),
                Pair("Lesbiana", "lesbiana"),
            ),
        )

    private open class UriPartFilter(
        displayName: String,
        private val vals: Array<Pair<String, String>>,
    ) : AnimeFilter.Select<String>(displayName, vals.map { it.first }.toTypedArray()) {
        fun toUriPart() = vals[state].second
    }
}
