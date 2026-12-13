package eu.kanade.tachiyomi.animeextension.es.animeninjax

import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import keiyoushi.utils.firstInstanceOrNull

object Filters {

    val FILTER_LIST get() = AnimeFilterList(
        GenreFilter(),
        YearFilter(),
        TypeFilter(),
    )

    fun getQueryParameters(filters: AnimeFilterList): List<Pair<String, String>> {
        val genre = filters.firstInstanceOrNull<GenreFilter>()?.toUriPart()
        val year = filters.firstInstanceOrNull<YearFilter>()?.toUriPart()
        val type = filters.firstInstanceOrNull<TypeFilter>()?.toUriPart()

        val params = mutableListOf<Pair<String, String>>()

        if (!genre.isNullOrEmpty()) params.add("genre" to genre)
        if (!year.isNullOrEmpty()) params.add("year" to year)
        if (!type.isNullOrEmpty()) params.add("type" to type)

        return params
    }

    class GenreFilter : UriPartFilter(
        "Género",
        arrayOf(
            Pair("Seleccionar", ""),
            Pair("Accion", "accion"),
            Pair("Animación", "animacion"),
            Pair("Antropomórfico", "antropomorfico"),
            Pair("Artes Marciales", "artes-marciales"),
            Pair("Audio Castellano", "audio-castellano"),
            Pair("Audio Latino", "audio-latino"),
            Pair("Aventura", "aventura"),
            Pair("BL", "bl"),
            Pair("Carreras", "carreras"),
            Pair("Ciencia Ficción", "ciencia-ficcion"),
            Pair("Comedia", "comedia"),
            Pair("Cosas de la vida", "cosas-de-la-vida"),
            Pair("Crime", "crime"),
            Pair("Deportes", "deportes"),
            Pair("Detectives", "detectives"),
            Pair("Drama", "drama"),
            Pair("Ecchi", "ecchi"),
            Pair("Elenco Adulto", "elenco-adulto"),
            Pair("Erótico", "erotico"),
            Pair("Escolares", "escolares"),
            Pair("Espacial", "espacial"),
            Pair("Familia", "familia"),
            Pair("Fantasia", "fantasia"),
            Pair("GL", "gl"),
            Pair("Gore", "gore"),
            Pair("Gourmet", "gourmet"),
            Pair("Guerra y política", "guerra-y-politica"),
            Pair("Harem", "harem"),
            Pair("Hentai", "hentai"),
            Pair("Histórico", "historico"),
            Pair("Idol", "idol"),
            Pair("Idols (Hombre)", "idols-hombre"),
            Pair("Idols (Mujer)", "idols-mujer"),
            Pair("Infantil", "infantil"),
            Pair("Isekai", "isekai"),
            Pair("Josei", "josei"),
            Pair("Juegos Estrategia", "juegos-estrategia"),
            Pair("Kids", "kids"),
            Pair("Mahou Shoujo", "mahou-shoujo"),
            Pair("Mecha", "mecha"),
            Pair("Militar", "militar"),
            Pair("Misterio", "misterio"),
            Pair("Mitología", "mitologia"),
            Pair("Musica", "musica"),
            Pair("Parodia", "parodia"),
            Pair("Psicológico", "psicologico"),
            Pair("Recuentos de la Vida", "recuentos-de-la-vida"),
            Pair("Romance", "romance"),
            Pair("Samurai", "samurai"),
            Pair("Sci-Fi", "sci-fi"),
            Pair("Seinen", "seinen"),
            Pair("Shoujo", "shoujo"),
            Pair("Shoujo Ai", "shoujo-ai"),
            Pair("Shounen", "shounen"),
            Pair("Shounen Ai", "shounen-ai"),
            Pair("Slice of Life", "slice-of-life"),
            Pair("Sobrenatural", "sobrenatural"),
            Pair("Superpoderes", "superpoderes"),
            Pair("Suspenso", "suspenso"),
            Pair("Terror", "terror"),
            Pair("Thriller", "thriller"),
            Pair("Vampiros", "vampiros"),
            Pair("Ver Anime", "ver-anime"),
            Pair("Western", "western"),
        ),
    )

    class YearFilter : UriPartFilter(
        "Año",
        arrayOf(
            Pair("Seleccionar", ""),
            Pair("2026", "2026"),
            Pair("2025", "2025"),
            Pair("2024", "2024"),
            Pair("2023", "2023"),
            Pair("2022", "2022"),
            Pair("2021", "2021"),
            Pair("2020", "2020"),
            Pair("2019", "2019"),
            Pair("2018", "2018"),
            Pair("2017", "2017"),
            Pair("2016", "2016"),
            Pair("2015", "2015"),
            Pair("2014", "2014"),
            Pair("2013", "2013"),
            Pair("2012", "2012"),
            Pair("2011", "2011"),
            Pair("2010", "2010"),
            Pair("2009", "2009"),
            Pair("2008", "2008"),
            Pair("2007", "2007"),
            Pair("2006", "2006"),
            Pair("2005", "2005"),
            Pair("2004", "2004"),
            Pair("2003", "2003"),
            Pair("2002", "2002"),
            Pair("2001", "2001"),
            Pair("2000", "2000"),
            Pair("1999", "1999"),
            Pair("1998", "1998"),
            Pair("1997", "1997"),
            Pair("1996", "1996"),
            Pair("1995", "1995"),
            Pair("1994", "1994"),
            Pair("1993", "1993"),
            Pair("1992", "1992"),
            Pair("1991", "1991"),
            Pair("1990", "1990"),
            Pair("1989", "1989"),
            Pair("1988", "1988"),
            Pair("1987", "1987"),
            Pair("1986", "1986"),
            Pair("1985", "1985"),
            Pair("1984", "1984"),
            Pair("1983", "1983"),
            Pair("1982", "1982"),
            Pair("1981", "1981"),
            Pair("1980", "1980"),
            Pair("1979", "1979"),
            Pair("1978", "1978"),
            Pair("1976", "1976"),
        ),
    )

    class TypeFilter : UriPartFilter(
        "Tipo",
        arrayOf(
            Pair("Todos", ""),
            Pair("Series de TV", "anime"),
            Pair("Películas", "pelicula"),
        ),
    )

    open class UriPartFilter(displayName: String, private val vals: Array<Pair<String, String>>) :
        AnimeFilter.Select<String>(displayName, vals.map { it.first }.toTypedArray()) {
        fun toUriPart(): String = vals[state].second
    }
}
