package eu.kanade.tachiyomi.animeextension.es.tioanimeh

import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilter.CheckBox
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import keiyoushi.utils.firstInstance
import java.util.Calendar

object TioAnimeHFilters {

    open class QueryPartFilter(displayName: String, val vals: Array<Pair<String, String>>) :
        AnimeFilter.Select<String>(
            displayName,
            vals.map { it.first }.toTypedArray(),
        ) {
        fun toQueryParameter(name: String): Pair<String, String>? =
            vals[state].second.takeIf { it.isNotEmpty() }?.let { name to it }
    }

    open class CheckBoxFilterList(name: String, values: List<CheckBox>) : AnimeFilter.Group<AnimeFilter.CheckBox>(name, values)

    private class CheckBoxVal(val value: String, name: String) : AnimeFilter.CheckBox(name, false)

    private inline fun <reified R> AnimeFilterList.parseCheckbox(name: String): List<Pair<String, String>> =
        (this.firstInstance<R>() as CheckBoxFilterList).state
            .filter { it.state }
            .map { "$name[]" to (it as CheckBoxVal).value }

    private inline fun <reified R> AnimeFilterList.asQueryPart(name: String): Pair<String, String>? =
        (this.firstInstance<R>() as QueryPartFilter).toQueryParameter(name)

    private fun Array<Pair<String, String>>.toCheckBoxVal(): List<CheckBox> = map { CheckBoxVal(it.second, it.first) }

    private fun Pair<String, String>.withYearSuffix(): Pair<String, String> =
        first to "$second,${Calendar.getInstance().get(Calendar.YEAR)}"

    internal fun getSearchParameters(filters: AnimeFilterList, origen: TioAnimeHFiltersData.ORIGEN): List<Pair<String, String>> {
        if (filters.isEmpty()) return emptyList()

        return buildList {
            when (origen) {
                TioAnimeHFiltersData.ORIGEN.ANIME -> {
                    addAll(filters.parseCheckbox<TypesFilter>("type"))
                    addAll(filters.parseCheckbox<AnimeGenresFilter>("genero"))
                    filters.asQueryPart<YearsFilter>("year")?.let { add(it.withYearSuffix()) }
                    filters.asQueryPart<StatesFilter>("status")?.let(::add)
                    filters.asQueryPart<SortFilter>("sort")?.let(::add)
                }
                else -> {
                    filters.asQueryPart<HentaiGenresFilter>("genero")?.let(::add)
                }
            }
        }
    }

    private val ANIME_FILTER_LIST get() = AnimeFilterList(
        AnimeFilter.Header("La busqueda por texto ignora el filtro"),
        TypesFilter(),
        AnimeGenresFilter(),
        YearsFilter(),
        StatesFilter(),
        SortFilter(),
    )

    private val HENTAI_FILTER_LIST get() = AnimeFilterList(
        AnimeFilter.Header("La busqueda por texto ignora el filtro"),
        HentaiGenresFilter(),
    )

    fun getFilterList(origen: TioAnimeHFiltersData.ORIGEN) = when (origen) {
        TioAnimeHFiltersData.ORIGEN.ANIME -> ANIME_FILTER_LIST
        else -> HENTAI_FILTER_LIST
    }

    class TypesFilter : CheckBoxFilterList("Tipo", TioAnimeHFiltersData.TYPES.toCheckBoxVal())
    class AnimeGenresFilter : CheckBoxFilterList("Género", TioAnimeHFiltersData.ANIME_GENRES.toCheckBoxVal())
    class HentaiGenresFilter : QueryPartFilter("Género", TioAnimeHFiltersData.HENTAI_GENRES)
    class YearsFilter : QueryPartFilter("Año", TioAnimeHFiltersData.YEARS)
    class StatesFilter : QueryPartFilter("Estado", TioAnimeHFiltersData.STATES)
    class SortFilter : QueryPartFilter("Orden", TioAnimeHFiltersData.SORT)

    object TioAnimeHFiltersData {
        val YEARS = arrayOf(Pair("Todos", "")) + (1950..Calendar.getInstance().get(Calendar.YEAR)).map { Pair("$it", "$it") }.reversed().toTypedArray()

        val TYPES = arrayOf(
            Pair("TV", "0"),
            Pair("Película", "1"),
            Pair("OVA", "2"),
            Pair("Especial", "3"),
        )

        val ANIME_GENRES = arrayOf(
            Pair("Acción", "accion"),
            Pair("Artes Marciales", "artes-marciales"),
            Pair("Aventuras", "aventura"),
            Pair("Carreras", "carreras"),
            Pair("Ciencia Ficción", "ciencia-ficcion"),
            Pair("Comedia", "comedia"),
            Pair("Demencia", "demencia"),
            Pair("Demonios", "demonios"),
            Pair("Deportes", "deportes"),
            Pair("Drama", "drama"),
            Pair("Ecchi", "ecchi"),
            Pair("Escolares", "escolares"),
            Pair("Espacial", "espacial"),
            Pair("Fantasía", "fantasia"),
            Pair("Harem", "harem"),
            Pair("Historico", "historico"),
            Pair("Infantil", "infantil"),
            Pair("Josei", "josei"),
            Pair("Juegos", "juegos"),
            Pair("Magia", "magia"),
            Pair("Mecha", "mecha"),
            Pair("Militar", "militar"),
            Pair("Misterio", "misterio"),
            Pair("Música", "musica"),
            Pair("Parodia", "parodia"),
            Pair("Policía", "policia"),
            Pair("Psicológico", "psicologico"),
            Pair("Recuentos de la vida", "recuentos-de-la-vida"),
            Pair("Romance", "romance"),
            Pair("Samurai", "samurai"),
            Pair("Seinen", "seinen"),
            Pair("Shoujo", "shoujo"),
            Pair("Shounen", "shounen"),
            Pair("Sobrenatural", "sobrenatural"),
            Pair("Superpoderes", "superpoderes"),
            Pair("Suspenso", "suspenso"),
            Pair("Terror", "terror"),
            Pair("Vampiros", "vampiros"),
            Pair("Yaoi", "yaoi"),
            Pair("Yuri", "yuri"),
        )

        val HENTAI_GENRES = arrayOf(
            Pair("Ahegao", "ahegao"),
            Pair("Anal", "anal"),
            Pair("Bestialidad", "bestialidad"),
            Pair("Bondage", "bondage"),
            Pair("Chikan", "chikan"),
            Pair("Comedia", "comedia"),
            Pair("Enfermeras", "enfermeras"),
            Pair("Escolar", "escolar"),
            Pair("Fantasia", "fantasia"),
            Pair("Futanari", "futanari"),
            Pair("Gangbang", "gangbang"),
            Pair("Harem", "harem"),
            Pair("Incesto", "incesto"),
            Pair("Vamp", "vamp"),
            Pair("Maids", "maids"),
            Pair("Milf", "milf"),
            Pair("Netorare", "netorare"),
            Pair("Masturbacion", "masturbacion"),
            Pair("Romance", "romance"),
            Pair("Shota", "shota"),
            Pair("Tentaculos", "tentaculos"),
            Pair("Tetonas", "tetonas"),
            Pair("Violacion", "violacion"),
            Pair("Virgenes", "virgenes"),
            Pair("Yaoi", "yaoi"),
            Pair("Yuri", "yuri"),
            Pair("Demonios", "demonios"),
            Pair("Felacion", "felacion"),
        )

        val STATES = arrayOf(
            Pair("Finalizado", "2"),
            Pair("En emisión", "1"),
            Pair("Próximamente", "3"),
        )

        val SORT = arrayOf(
            Pair("Mas Reciente", "recent"),
            Pair("Menos Reciente", "-recent"),
        )

        enum class ORIGEN {
            ANIME,
            HENTAI,
        }
    }
}
