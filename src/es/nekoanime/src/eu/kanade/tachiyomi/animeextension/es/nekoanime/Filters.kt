package eu.kanade.tachiyomi.animeextension.es.nekoanime

import android.os.Build
import androidx.annotation.RequiresApi
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList

object Filters {

    @RequiresApi(Build.VERSION_CODES.O)
    val FILTER_LIST get() = AnimeFilterList(
        GenreFilter(),
        StatusFilter(),
        TypeFilter(),
        SortFilter(),
    )

    class GenreFilter : AnimeFilter.Select<String>(
        "Género",
        GENRES.map { it.first }.toTypedArray(),
    )

    class StatusFilter : AnimeFilter.Select<String>(
        "Estado",
        arrayOf("Todos", "En emisión", "Finalizado"),
    )

    class TypeFilter : AnimeFilter.Select<String>(
        "Tipo",
        arrayOf("Todos", "Serie", "Película", "OVA", "ONA"),
    )

    class SortFilter : AnimeFilter.Select<String>(
        "Ordenar por",
        arrayOf("Recientes", "Nombre A-Z", "Nombre Z-A", "Más vistos"),
    )

    val GENRES = listOf(
        "Todos" to "",
        "Acción" to "accion",
        "Aventura" to "aventura",
        "Carreras" to "autos",
        "Comedia" to "comedia",
        "Vanguardia" to "demencia",
        "Mitología" to "demonios",
        "Misterio" to "misterio",
        "Drama" to "drama",
        "Ecchi" to "ecchi",
        "Fantasía" to "fantasia",
        "Juego de Estrategia" to "juegos",
        "Histórico" to "historico",
        "Horror" to "terror",
        "Niños" to "ninos",
        "Magia" to "magia",
        "Artes Marciales" to "artes-marciales",
        "Mecha" to "mecha",
        "Música" to "musica",
        "Parodia" to "parodia",
        "Samurai" to "samurai",
        "Romance" to "romance",
        "Escolar" to "colegial",
        "Sci-Fi" to "sci-fi",
        "Shoujo" to "shoujo",
        "Girls Love" to "girls-love",
        "Shounen" to "shounen",
        "Boys Love" to "boys-love",
        "Espacio" to "space",
        "Deportes" to "Deportes",
        "Superpoderes" to "super-poderes",
        "Vampiros" to "vampiros",
        "Isekai" to "isekai",
        "Erótica" to "erotica",
        "Harem" to "harem",
        "Recuentos de la Vida" to "slice-of-life",
        "Sobrenatural" to "sobrenatural",
        "Militar" to "militar",
        "Detective" to "policial",
        "Psicológico" to "psicologico",
        "Suspenso" to "thriller",
        "Seinen" to "seinen",
        "Josei" to "josei",
        "Viaje en el Tiempo" to "time-travel",
        "Delincuentes" to "delincuentes",
        "Polígono Amoroso" to "love-polygon",
        "Gore" to "gore",
        "Elenco Adulto" to "adult-cast",
        "Reencarnación" to "reencarnacion",
        "Supervivencia" to "survival",
    )

    fun getGenreSlug(filter: GenreFilter): String {
        val index = filter.state
        return GENRES.getOrNull(index)?.second ?: ""
    }
}
