package net.spin.ao3.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import net.spin.ao3.data.model.SearchFilters
import net.spin.ao3.data.model.SortOption
import net.spin.ao3.data.model.urlDecode
import net.spin.ao3.data.model.urlEncode

/** App navigation routes. */
sealed class Route {
    data object Home : Route()
    data class Search(val filters: SearchFilters, val sort: SortOption) : Route()
    data class Detail(val workId: Long) : Route()
    data class Reader(val workId: Long, val chapterIndex: Int) : Route()
    data class Author(val username: String) : Route()

    /**
     * Serializes the route. Free-text fields are URL-encoded (see
     * [net.spin.ao3.data.model.urlEncode]) so a query or username containing the
     * \u0001 separator (or any other character) round-trips safely.
     */
    fun serialize(): String = when (this) {
        Home -> "home"
        is Search -> "search\u0001${urlEncode(filters.serialize())}\u0001${urlEncode(sort.name)}"
        is Detail -> "detail\u0001$workId"
        is Reader -> "reader\u0001$workId\u0001$chapterIndex"
        is Author -> "author\u0001${urlEncode(username)}"
    }

    companion object {
        fun deserialize(s: String): Route {
            val p = s.split("\u0001")
            return when (p.getOrNull(0)) {
                "search" -> Route.Search(
                    SearchFilters.parse(urlDecode(p.getOrNull(1) ?: "")),
                    runCatching { SortOption.valueOf(urlDecode(p.getOrNull(2) ?: "BEST_MATCH")) }
                        .getOrDefault(SortOption.BEST_MATCH),
                )
                "detail" -> Route.Detail(p.getOrNull(1)?.toLongOrNull() ?: 0L)
                "reader" -> Route.Reader(
                    p.getOrNull(1)?.toLongOrNull() ?: 0L,
                    p.getOrNull(2)?.toIntOrNull() ?: 0,
                )
                "author" -> Route.Author(urlDecode(p.getOrNull(1) ?: ""))
                else -> Route.Home
            }
        }
    }
}

/** Simple back-stack navigation, saveable across configuration changes. */
class NavController(initial: List<Route> = listOf(Route.Home)) {
    private val _stack = mutableStateListOf<Route>().apply { addAll(initial) }
    val stack: List<Route> get() = _stack
    val current: Route get() = _stack.last()
    val canGoBack: Boolean get() = _stack.size > 1

    /** +1 for a push, -1 for a pop; drives the enter/exit slide direction.
     *  Estado Compose: tras restaurar el proceso, un Int plano volvía a +1 y el
     *  primer «atrás» deslizaba en dirección forward. */
    var lastDirection by mutableIntStateOf(1)
        private set

    fun push(route: Route) {
        if (_stack.lastOrNull() != route) {
            lastDirection = 1
            _stack.add(route)
        }
    }

    fun pop() {
        if (_stack.size > 1) {
            lastDirection = -1
            _stack.removeAt(_stack.lastIndex)
        }
    }
}

@Composable
fun rememberNavController(): NavController {
    val saver = listSaver<NavController, String>(
        save = { it.stack.map(Route::serialize) },
        restore = { NavController(it.map(Route.Companion::deserialize)) },
    )
    return rememberSaveable(saver = saver) { NavController() }
}
