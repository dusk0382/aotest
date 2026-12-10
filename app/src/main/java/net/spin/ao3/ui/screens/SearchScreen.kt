package net.spin.ao3.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.rememberSearchBarState
import net.spin.ao3.ui.components.Ao3MenuPopup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import android.util.Log
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.spin.ao3.R
import net.spin.ao3.data.AppContainer
import net.spin.ao3.data.model.AutocompleteType
import net.spin.ao3.data.model.CATEGORY_OPTIONS
import net.spin.ao3.data.model.FacetKind
import net.spin.ao3.data.model.FilterFacets
import net.spin.ao3.data.model.FilterOption
import net.spin.ao3.data.model.LANGUAGE_OPTIONS
import net.spin.ao3.data.model.RATING_OPTIONS
import net.spin.ao3.data.model.SearchFilters
import net.spin.ao3.data.model.SortOption
import net.spin.ao3.data.model.WARNING_OPTIONS
import net.spin.ao3.data.model.WorkSummary
import net.spin.ao3.ui.components.AutocompleteTagField
import net.spin.ao3.ui.components.activeTagSegment
import net.spin.ao3.ui.components.appendCommittedTag
import net.spin.ao3.ui.components.committedTagSegments
import net.spin.ao3.ui.components.EmptyState
import net.spin.ao3.ui.components.AdaptiveSheet
import net.spin.ao3.ui.components.PrimaryCtaButton
import net.spin.ao3.ui.components.SecondaryTonalButton
import net.spin.ao3.ui.components.removeCommittedTag
import net.spin.ao3.ui.components.replaceActiveSegment
import net.spin.ao3.ui.components.TagChip
import net.spin.ao3.ui.components.WorkCard
import net.spin.ao3.util.formatCount
import net.spin.ao3.util.usernameFromAuthorUrl

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchScreen(
    container: AppContainer,
    filters: SearchFilters,
    sort: SortOption,
    onBack: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onOpenTag: (String) -> Unit,
    onOpenAuthor: (String) -> Unit = {},
) {
    var currentFilters by remember { mutableStateOf(filters) }
    var currentSort by remember { mutableStateOf(sort) }
    var results by remember { mutableStateOf<List<WorkSummary>>(emptyList()) }
    // `page` (más abajo) vive en remember(searchKey): sobrevive al ir y venir
    // mientras la identidad de búsqueda no cambie; no frente a muerte de proceso.
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var noMorePages by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filtersNotApplied by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    // Sidebar facets (suggested tags with counts) of the current listing.
    var facets by remember { mutableStateOf<FilterFacets?>(null) }
    // Total number of matching works ("N Works found"), for the results header.
    var totalResults by remember { mutableStateOf<Int?>(null) }
    // Editable copy of the query shown in the search field below the bar.
    var queryDraft by remember(currentFilters.query) { mutableStateOf(currentFilters.query) }
    val scope = rememberCoroutineScope()
    // `online` se colecta dentro de SearchOfflineBanner (hoja): un toggle de
    // conectividad ya no recompone esta pantalla entera con su lista.

    // Scroll + paginación sobreviven a la navegación vía ScrollStore (key = identidad
    // de la búsqueda), no vía SaveableStateRegistry anidado — este último no
    // restauraba LazyListState dentro de AnimatedContent en este dispositivo.
    // La identidad sigue a los filtros ACTUALES (currentFilters), no a los de la
    // ruta: si el usuario edita filtros, cambia el listado y una posición guardada
    // bajo la identidad anterior pertenece a otro conjunto de resultados.
    val searchKey = remember(currentFilters, currentSort) { "${currentFilters.serialize()}|${currentSort.name}" }
    val saved = remember(searchKey) { container.scrollStore.getSearch(searchKey) }
    val listState = remember(searchKey) {
        if (saved != null) LazyListState(saved.index, saved.offset) else LazyListState()
    }
    var page by remember(searchKey) { mutableIntStateOf(saved?.page ?: 1) }
    // Snapshot de la posición/página restauradas (capturado antes de que
    // fetchFirst pise `page` y antes de que el LazyColumn recorte el índice).
    val restoredScroll = remember(searchKey) { saved?.let { it.index to it.offset } ?: (0 to 0) }
    val restoredPage = remember(searchKey) { saved?.page ?: 1 }
    var restorePending by remember(searchKey) {
        mutableStateOf(restoredPage > 1 || restoredScroll.first > 0 || restoredScroll.second > 0)
    }

    // Persiste la posición al salir. El efecto se clavea a la identidad de la
    // búsqueda: cada búsqueda guarda la suya; «Cargar más» avanza `page` y lo
    // que queda guardado es el valor vigente en el momento de salir.
    androidx.compose.runtime.DisposableEffect(searchKey) {
        onDispose {
            container.scrollStore.saveSearch(
                searchKey,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                page,
            )
        }
    }

    // Job cancelable: cambiar filtros/orden rápido ya no apila fetches tras
    // el Mutex que pintan resultados del orden viejo (la ficha ya lo hacía así).
    var fetchJob by remember { mutableStateOf<Job?>(null) }

    fun fetchFirst(forceRefresh: Boolean = false) {
        fetchJob?.cancel()
        loading = true
        error = null
        filtersNotApplied = false
        var thisJob: Job? = null
        thisJob = scope.launch {
            val t0 = System.currentTimeMillis()
            try {
                val result = container.client.search(
                    currentFilters, 1, currentSort, forceRefresh = forceRefresh,
                )
                results = result.works
                filtersNotApplied = !result.filtersApplied
                facets = result.facets
                totalResults = result.total
                page = 1
                noMorePages = false
                Log.d("SearchScreen", "fetchFirst OK: ${result.works.size} obras en ${System.currentTimeMillis() - t0}ms")
                // Prefetch de la página 2 en idle (patrón de Autor): el primer
                // «Cargar más» deja de esperar la red serializada.
                if (results.size >= 20) {
                    scope.launch {
                        runCatching { container.client.search(currentFilters, 2, currentSort) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("SearchScreen", "fetchFirst falló tras ${System.currentTimeMillis() - t0}ms: ${e.message}")
                error = e.message ?: "Error de red"
            } finally {
                if (fetchJob === thisJob) loading = false
            }
            val resetScroll = !restorePending
            if (resetScroll && error == null && results.isNotEmpty()) {
                withTimeoutOrNull(3_000) { listState.scrollToItem(0) }
            }
            Log.d("SearchScreen", "fetchFirst terminó tras ${System.currentTimeMillis() - t0}ms")
        }
        fetchJob = thisJob
    }

    /** Applies the text in the search field (item: keeps the results + filters). */
    fun submitQuery() {
        val q = queryDraft.trim()
        if (q == currentFilters.query) {
            // Reenvío explícito de la MISMA búsqueda: refrescar de verdad
            // (sin esto devolvía siempre el hit de caché).
            fetchFirst(forceRefresh = true)
        } else {
            currentFilters = currentFilters.copy(query = q)
        }
    }

    fun fetchMore() {
        if (loadingMore || loading) return
        loadingMore = true
        scope.launch {
            try {
                val more = container.client.search(currentFilters, page + 1, currentSort).works
                if (more.isEmpty()) {
                    error = null
                    noMorePages = true
                } else {
                    // AO3 puede repetir obras entre páginas cuando el orden cambia
                    // entre peticiones (sorts dinámicos como UPDATED/KUDOS): un id
                    // duplicado rompe el LazyColumn (key = work.id) con
                    // «Key was already used». Solo se añaden los ids nuevos.
                    val known = results.mapTo(HashSet()) { it.id }
                    results = results + more.filter { known.add(it.id) }
                    page += 1
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Error de red"
            } finally {
                loadingMore = false
            }
        }
    }

    LaunchedEffect(currentFilters, currentSort) { fetchFirst() }

    LaunchedEffect(searchKey) {
        if (!restorePending) return@LaunchedEffect
        while (loading) delay(50)
        if (error == null && restoredPage > 1) {
            repeat(restoredPage - 1) {
                if (noMorePages || error != null) return@repeat
                fetchMore()
                while (loadingMore) delay(50)
            }
        }
        if (restoredScroll.first > 0 || restoredScroll.second > 0) {
            withTimeoutOrNull(3_000) {
                listState.scrollToItem(restoredScroll.first, restoredScroll.second)
            }
        }
        restorePending = false
    }

    val activeFilterCount = activeFilterCount(currentFilters)

    Scaffold(
        // Fondo un paso por debajo de las tarjetas (surfaceContainerLow):
        // cada resultado se lee como un objeto, no como texto flotando.
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            val searchBarState = rememberSearchBarState()
            val queryState = rememberTextFieldState(queryDraft)
            LaunchedEffect(queryDraft) {
                if (queryState.text.toString() != queryDraft) {
                    queryState.setTextAndPlaceCursorAtEnd(queryDraft)
                }
            }
            LaunchedEffect(Unit) {
                snapshotFlow { queryState.text.toString() }.collect { text ->
                    if (text != queryDraft) queryDraft = text
                }
            }
            AppBarWithSearch(
                state = searchBarState,
                inputField = {
                    SearchBarDefaults.InputField(
                        textFieldState = queryState,
                        searchBarState = searchBarState,
                        onSearch = { submitQuery() },
                        placeholder = { Text(stringResource(R.string.home_search_placeholder)) },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showFilters = true }) {
                            Icon(
                                Icons.Default.Tune,
                                contentDescription = if (activeFilterCount > 0) {
                                    "Filtros, $activeFilterCount activos"
                                } else "Filtros",
                                tint = if (activeFilterCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (activeFilterCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 4.dp, end = 4.dp)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clearAndSetSemantics {},
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    activeFilterCount.coerceAtMost(9).toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "Ordenar: ${currentSort.label}",
                                tint = if (currentSort != SortOption.BEST_MATCH) {
                                    MaterialTheme.colorScheme.primary
                                } else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Ao3MenuPopup(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            SortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    trailingIcon = if (option == currentSort) {
                                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    onClick = { currentSort = option; menuOpen = false },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchOfflineBanner(container)
            Box(Modifier.weight(1f)) {
        when {
            // Con resultados en pantalla, refetch (filtro/orden/PTR) NO salta a
            // skeleton: la lista se queda y el PTR de abajo muestra el progreso.
            loading && results.isEmpty() -> SearchLoadingState()
            error != null && results.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(friendlySearchError(error), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    PrimaryCtaButton(onClick = { fetchFirst() }) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Reintentar")
                    }
                }
            }
            results.isEmpty() -> Box(Modifier.fillMaxSize()) {
                val hasFilters = activeFilterCount(currentFilters) > 0
                EmptyState(
                    icon = Icons.Default.Search,
                    title = "Sin resultados",
                    actionLabel = if (hasFilters) "Limpiar filtros" else null,
                    onAction = {
                        currentFilters = SearchFilters(query = currentFilters.query, tag = currentFilters.tag)
                    },
                )
            }
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = when { maxWidth >= 1200.dp -> 3; maxWidth >= 840.dp -> 2; else -> 1 }
            // Filas de la cuadrícula pre-partidas en composición (antes se
            // re-chunkeaba la lista en cada recomposición del builder).
            val gridRows = remember(results, columns) { results.chunked(columns) }
            PullToRefreshBox(
                isRefreshing = loading,
                onRefresh = { fetchFirst(forceRefresh = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Cabecera solo cuando aporta: filtros activos u orden distinto
                // del default. El recuento «N resultados» no ayuda a elegir.
                if (activeFilterCount(currentFilters) > 0 || currentSort != SortOption.BEST_MATCH) {
                    item(key = "activeFilters") {
                        ActiveFilterSummary(currentFilters, currentSort)
                    }
                }
                if (filtersNotApplied) {
                    item(key = "filtersWarning") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Text(
                                "Los filtros no se aplicaron: la búsqueda no coincide con un fandom/tag de AO3. " +
                                    "Elige un fandom en \"Explorar fandoms\" o en el campo \"Fandom / tag a explorar\" para filtrar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
                if (columns == 1) {
                    items(results, key = { it.id }, contentType = { "card" }) { work ->
                        WorkCard(
                            work = work,
                            modifier = Modifier.animateItem(),
                            onTagClick = onOpenTag,
                            onAuthorClick = usernameFromAuthorUrl(work.authorUrl)?.let { name -> { onOpenAuthor(name) } },
                            onClick = { onOpenDetail(work.id) },
                        )
                    }
                } else {
                    items(gridRows, key = { it.first().id }, contentType = { "cardRow" }) { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.animateItem(),
                        ) {
                            row.forEach { work ->
                                Box(Modifier.weight(1f)) {
                                    WorkCard(
                                        work = work,
                                        onTagClick = onOpenTag,
                                        onAuthorClick = usernameFromAuthorUrl(work.authorUrl)?.let { name -> { onOpenAuthor(name) } },
                                        onClick = { onOpenDetail(work.id) },
                                    )
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                item(key = "footer") {
                    if (error != null) {
                        Text(
                            friendlySearchError(error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    if (loading || loadingMore) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            LoadingIndicator(Modifier.size(28.dp))
                        }
                    } else if (noMorePages) {
                        Text(
                            "No hay más resultados",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        SecondaryTonalButton(
                            onClick = { fetchMore() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Cargar más")
                        }
                    }
                }
            }
            }
        }
    }
    }
    }
    }

    if (showFilters) {
        FilterSheet(
            initial = currentFilters,
            facets = facets,
            container = container,
            onDismiss = { showFilters = false },
            onApply = { newFilters ->
                showFilters = false
                currentFilters = newFilters
            },
        )
    }
}

private fun activeFilterCount(f: SearchFilters): Int {
    var n = 0
    if (f.tag != null) n++
    if (f.includeTags.isNotBlank()) n++
    if (f.excludeTags.isNotBlank()) n++
    if (f.rating != null) n++
    n += f.warnings.size
    n += f.categories.size
    if (f.excludeRating != null) n++
    n += f.excludeWarnings.size
    n += f.excludeCategories.size
    if (f.fandomIds.isNotEmpty()) n++
    if (f.characterIds.isNotEmpty()) n++
    if (f.relationshipIds.isNotEmpty()) n++
    if (f.freeformIds.isNotEmpty()) n++
    if (f.excludeFandomIds.isNotEmpty()) n++
    if (f.excludeCharacterIds.isNotEmpty()) n++
    if (f.excludeRelationshipIds.isNotEmpty()) n++
    if (f.excludeFreeformIds.isNotEmpty()) n++
    if (f.completeOnly) n++
    if (f.crossoverOnly) n++
    if (f.excludeCrossover) n++
    if (f.partOfSeries) n++
    if (f.language != null) n++
    if (f.wordsFrom.isNotBlank()) n++
    if (f.wordsTo.isNotBlank()) n++
    if (f.dateFrom.isNotBlank()) n++
    if (f.dateTo.isNotBlank()) n++
    return n
}

@Composable
private fun ActiveFilterSummary(f: SearchFilters, sort: SortOption) {
    val parts = mutableListOf<String>()
    f.tag?.let { parts.add(it) }
    f.rating?.let { r -> RATING_OPTIONS.firstOrNull { it.id == r }?.let { parts.add("Rating: ${it.label}") } }
    f.warnings.forEach { w -> WARNING_OPTIONS.firstOrNull { it.id == w }?.let { parts.add("⚠ ${it.label}") } }
    f.categories.forEach { c -> CATEGORY_OPTIONS.firstOrNull { it.id == c }?.let { parts.add(it.label) } }
    if (f.completeOnly) parts.add("Completadas")
    if (f.crossoverOnly) parts.add("Solo crossover")
    if (f.excludeCrossover) parts.add("Sin crossovers")
    if (f.partOfSeries) parts.add("Parte de serie")
    f.language?.let { l -> LANGUAGE_OPTIONS.firstOrNull { it.code == l }?.let { parts.add("Idioma: ${it.label}") } }
    if (f.wordsFrom.isNotBlank() || f.wordsTo.isNotBlank()) parts.add("${f.wordsFrom}-${f.wordsTo} palabras")
    if (f.dateFrom.isNotBlank() || f.dateTo.isNotBlank()) parts.add("${f.dateFrom} → ${f.dateTo}")
    if (f.includeTags.isNotBlank()) parts.add("Incluir: ${f.includeTags}")
    if (f.excludeTags.isNotBlank()) parts.add("Excluir: ${f.excludeTags}")
    f.excludeRating?.let { r -> RATING_OPTIONS.firstOrNull { it.id == r }?.let { parts.add("Sin: ${it.label}") } }
    f.excludeWarnings.forEach { w -> WARNING_OPTIONS.firstOrNull { it.id == w }?.let { parts.add("Sin ⚠: ${it.label}") } }
    f.excludeCategories.forEach { c -> CATEGORY_OPTIONS.firstOrNull { it.id == c }?.let { parts.add("Sin: ${it.label}") } }
    // Filtros activos como chips (tienen trabajo: recordar qué se pidió);
    // si no hay, solo el orden cuando no es el default.
    if (parts.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            parts.forEach { TagChip(it, MaterialTheme.colorScheme.primary) }
        }
    } else if (sort != SortOption.BEST_MATCH) {
        Text(
            "Ordenadas por ${sort.label}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FilterSheet(
    initial: SearchFilters,
    facets: FilterFacets?,
    container: AppContainer,
    onDismiss: () -> Unit,
    onApply: (SearchFilters) -> Unit,
) {
    var f by remember { mutableStateOf(initial) }

    // For a free-text query AO3's /works search page has NO sidebar, so we
    // resolve the query to a canonical tag and load THAT tag page's facets on
    // demand (characters, relationships, freeforms with result counts).
    var querySuggestions by remember { mutableStateOf<FilterFacets?>(null) }
    var suggestionsLoading by remember { mutableStateOf(false) }
    val suggestQuery = initial.tag ?: initial.query.takeIf { it.isNotBlank() }
    LaunchedEffect(suggestQuery) {
        querySuggestions = null
        if (suggestQuery == null) return@LaunchedEffect
        if (facets?.groups?.isNotEmpty() == true) return@LaunchedEffect
        suggestionsLoading = true
        querySuggestions = runCatching { container.client.searchFacets(suggestQuery) }.getOrNull()
        suggestionsLoading = false
    }
    val effectiveFacets = facets?.takeIf { it.groups.isNotEmpty() } ?: querySuggestions

    // Prefer the live sidebar facets (with result counts); fall back to the
    // static AO3 option tables when the listing has no filter sidebar.
    fun withCount(label: String, count: Int) = if (count > 0) "$label ($count)" else label
    // Memoizadas por facets: la hoja recompone por tecla en los autocompletes
    // y remapeaba todas las listas en cada recomposición.
    val ratingItems: List<FilterOption> = remember(effectiveFacets) {
        effectiveFacets?.groups?.firstOrNull { it.kind == FacetKind.RATING }?.include
            ?.map { FilterOption(it.id.toInt(), withCount(it.label, it.count)) }
            ?: RATING_OPTIONS
    }
    val warningItems: List<FilterOption> = remember(effectiveFacets) {
        effectiveFacets?.groups?.firstOrNull { it.kind == FacetKind.WARNING }?.include
            ?.map { FilterOption(it.id.toInt(), withCount(it.label, it.count)) }
            ?: WARNING_OPTIONS
    }
    val categoryItems: List<FilterOption> = remember(effectiveFacets) {
        effectiveFacets?.groups?.firstOrNull { it.kind == FacetKind.CATEGORY }?.include
            ?.map { FilterOption(it.id.toInt(), withCount(it.label, it.count)) }
            ?: CATEGORY_OPTIONS
    }
    val suggestionGroups = remember(effectiveFacets) {
        effectiveFacets?.groups
            ?.filter {
                it.kind == FacetKind.CHARACTER || it.kind == FacetKind.RELATIONSHIP ||
                    it.kind == FacetKind.FREEFORM || it.kind == FacetKind.FANDOM
            }
            ?.filter { it.include.isNotEmpty() }
            ?: emptyList()
    }

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 40.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Filtros de búsqueda", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(2.dp))
                    if (activeFilterCount(f) > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${activeFilterCount(f)} filtros activos",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (activeFilterCount(f) > 0) {
                    TextButton(onClick = { f = SearchFilters(query = f.query, tag = f.tag) }) {
                        Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Limpiar todo")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            AutocompleteTagField(
                label = "Fandom / tag a explorar",
                placeholder = "Escribe para buscar fandoms…",
                fetchSuggestions = { term -> container.client.autocomplete(AutocompleteType.FANDOM, term) },
                value = f.tag ?: "",
                onValueChange = { f = f.copy(tag = it.ifBlank { null }) },
                onSelectSuggestion = { s -> f = f.copy(tag = s.name) },
                singleSelect = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))

            if (suggestionsLoading || suggestionGroups.isNotEmpty()) {
                CollapsibleSection(
                    title = "Sugerencias de tags",
                    initiallyExpanded = true,
                ) {
                    if (suggestionsLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                            LoadingIndicator(Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Cargando tags relacionados…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    suggestionGroups.forEach { g ->
                        Text(
                            g.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            g.include.take(10).forEach { item ->
                                TagIncludeExcludeChip(
                                    label = item.label,
                                    count = item.count,
                                    included = facetIncluded(f, g.kind, item.id),
                                    excluded = facetExcluded(f, g.kind, item.id),
                                    onInclude = { f = toggleFacet(f, g.kind, item.id, include = true) },
                                    onExclude = { f = toggleFacet(f, g.kind, item.id, include = false) },
                                )
                            }
                        }
                        if (g.include.size > 10) {
                            Text(
                                "…y ${g.include.size - 10} más (búscalos en el bloque Avanzado)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            CollapsibleSection("Rating", initiallyExpanded = true) {
                IncExSection(
                    items = ratingItems,
                    included = { id -> f.rating == id },
                    excluded = { id -> f.excludeRating == id },
                    onToggleInclude = { id -> f = f.copy(rating = if (f.rating == id) null else id) },
                    onToggleExclude = { id -> f = f.copy(excludeRating = if (f.excludeRating == id) null else id) },
                )
                Spacer(Modifier.height(6.dp))
            }
            CollapsibleSection("Warnings", initiallyExpanded = true) {
                IncExSection(
                    items = warningItems,
                    included = { id -> id in f.warnings },
                    excluded = { id -> id in f.excludeWarnings },
                    onToggleInclude = { id -> f = f.copy(warnings = toggle(f.warnings, id)) },
                    onToggleExclude = { id -> f = f.copy(excludeWarnings = toggle(f.excludeWarnings, id)) },
                )
                Spacer(Modifier.height(6.dp))
            }
            CollapsibleSection("Categorías", initiallyExpanded = true) {
                IncExSection(
                    items = categoryItems,
                    included = { id -> id in f.categories },
                    excluded = { id -> id in f.excludeCategories },
                    onToggleInclude = { id -> f = f.copy(categories = toggle(f.categories, id)) },
                    onToggleExclude = { id -> f = f.copy(excludeCategories = toggle(f.excludeCategories, id)) },
                )
                Spacer(Modifier.height(6.dp))
            }
            CollapsibleSection("Idioma", initiallyExpanded = true) {
                var langOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(
                        onClick = { langOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            f.language?.let { l -> LANGUAGE_OPTIONS.firstOrNull { it.code == l }?.label ?: l } ?: "Cualquier idioma",
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                    }
                    Ao3MenuPopup(expanded = langOpen, onDismissRequest = { langOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Cualquier idioma") },
                            onClick = { f = f.copy(language = null); langOpen = false },
                        )
                        LANGUAGE_OPTIONS.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.label) },
                                onClick = { f = f.copy(language = opt.code); langOpen = false },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            CollapsibleSection(
                title = "Avanzado",
                subtitle = "Tags, estado, palabras y fechas",
                initiallyExpanded = false,
            ) {
                SectionLabel("Tags a incluir (elige de las sugerencias de AO3)")
            CategoryTagField(
                label = "Fandoms",
                type = AutocompleteType.FANDOM,
                accent = MaterialTheme.colorScheme.secondary,
                selected = f.fandomNames,
                onSelectedChange = { f = f.copy(fandomNames = it) },
                container = container,
            )
            Spacer(Modifier.height(8.dp))
            CategoryTagField(
                label = "Personajes",
                type = AutocompleteType.CHARACTER,
                accent = MaterialTheme.colorScheme.tertiary,
                selected = f.characterNames,
                onSelectedChange = { f = f.copy(characterNames = it) },
                container = container,
            )
            Spacer(Modifier.height(8.dp))
            CategoryTagField(
                label = "Relaciones",
                type = AutocompleteType.RELATIONSHIP,
                accent = MaterialTheme.colorScheme.primary,
                selected = f.relationshipNames,
                onSelectedChange = { f = f.copy(relationshipNames = it) },
                container = container,
            )
            Spacer(Modifier.height(8.dp))
            CategoryTagField(
                label = "Tags adicionales",
                type = AutocompleteType.FREEFORM,
                accent = MaterialTheme.colorScheme.onSurfaceVariant,
                selected = f.freeformNames,
                onSelectedChange = { f = f.copy(freeformNames = it) },
                container = container,
            )
            Spacer(Modifier.height(10.dp))

            SectionLabel("Tags a excluir (elige de las sugerencias de AO3)")
            AutocompleteTagField(
                label = "Excluir tags",
                placeholder = "Escribe un tag…",
                fetchSuggestions = { term -> container.client.autocomplete(AutocompleteType.TAG, term) },
                value = activeTagSegment(f.excludeTags),
                onValueChange = { active -> f = f.copy(excludeTags = replaceActiveSegment(f.excludeTags, active)) },
                onSelectSuggestion = { s -> f = f.copy(excludeTags = appendCommittedTag(f.excludeTags, s.name)) },
                chips = committedTagSegments(f.excludeTags),
                onRemoveChip = { i -> f = f.copy(excludeTags = removeCommittedTag(f.excludeTags, i)) },
                onSubmit = {
                    val active = activeTagSegment(f.excludeTags)
                    if (active.isNotBlank() &&
                        committedTagSegments(f.excludeTags).none { it.equals(active, ignoreCase = true) }
                    ) {
                        f = f.copy(excludeTags = appendCommittedTag(f.excludeTags, active))
                    }
                },
                accent = MaterialTheme.colorScheme.error,
                onAccent = MaterialTheme.colorScheme.onError,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Solo completadas", style = MaterialTheme.typography.bodyMedium)
                    Text("Oculta las obras sin terminar", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = f.completeOnly, onCheckedChange = { f = f.copy(completeOnly = it) })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Solo crossovers", style = MaterialTheme.typography.bodyMedium)
                    Text("Muestra solo obras con más de un fandom", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = f.crossoverOnly, onCheckedChange = {
                    f = f.copy(crossoverOnly = it, excludeCrossover = if (it) false else f.excludeCrossover)
                })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Excluir crossovers", style = MaterialTheme.typography.bodyMedium)
                    Text("Oculta las obras con más de un fandom", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = f.excludeCrossover, onCheckedChange = {
                    f = f.copy(excludeCrossover = it, crossoverOnly = if (it) false else f.crossoverOnly)
                })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Parte de una serie", style = MaterialTheme.typography.bodyMedium)
                    Text("Solo obras que pertenecen a una serie", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = f.partOfSeries, onCheckedChange = { f = f.copy(partOfSeries = it) })
            }
            Spacer(Modifier.height(10.dp))

            SectionLabel("Palabras")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = f.wordsFrom,
                    onValueChange = { f = f.copy(wordsFrom = it.filter { c -> c.isDigit() }) },
                    label = { Text("Mín.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = f.wordsTo,
                    onValueChange = { f = f.copy(wordsTo = it.filter { c -> c.isDigit() }) },
                    label = { Text("Máx.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))

                SectionLabel("Fechas (AAAA-MM-DD)")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = f.dateFrom,
                        onValueChange = { f = f.copy(dateFrom = it) },
                        label = { Text("Desde") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = f.dateTo,
                        onValueChange = { f = f.copy(dateTo = it) },
                        label = { Text("Hasta") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = { onApply(SearchFilters(query = f.query, tag = f.tag)) }) {
                    Text("Restablecer")
                }
                Spacer(Modifier.weight(1f))
                PrimaryCtaButton(onClick = { onApply(f) }) {
                    Text("Aplicar filtros")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchOfflineBanner(container: AppContainer) {
    val online by container.connectivity.online.collectAsState()
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = !online,
        enter = fadeIn(motion.defaultEffectsSpec()) +
            expandVertically(motion.defaultSpatialSpec()),
        exit = fadeOut(motion.defaultEffectsSpec()) +
            shrinkVertically(motion.defaultSpatialSpec()),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.CloudOff, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Sin conexión",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchLoadingState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LoadingIndicator(Modifier.size(32.dp))
        Text(
            "Buscando obras…",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        repeat(4) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Spacer(Modifier.fillMaxWidth(0.72f).height(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                    Spacer(Modifier.fillMaxWidth(0.38f).height(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                    Spacer(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                    Spacer(Modifier.fillMaxWidth(0.85f).height(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                }
            }
        }
    }
}

private fun friendlySearchError(raw: String?): String {
    val message = raw.orEmpty()
    return when {
        message.contains("timeout", ignoreCase = true) -> "AO3 está tardando demasiado en responder. Puedes reintentarlo ahora."
        message.contains("401") || message.contains("403") || message.contains("cloudflare", ignoreCase = true) -> "AO3 ha pedido una verificación. Reintenta en unos segundos."
        message.contains("Unable to resolve host", ignoreCase = true) || message.contains("network", ignoreCase = true) -> "No hay conexión disponible. Comprueba tu red y vuelve a intentarlo."
        message.isBlank() -> "No se pudo completar la búsqueda."
        else -> "No se pudo completar la búsqueda."
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CollapsibleSection(
    title: String,
    subtitle: String? = null,
    initiallyExpanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                subtitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "Contraer $title" else "Expandir $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        val motion = MaterialTheme.motionScheme
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
            exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
        ) {
            Column(Modifier.fillMaxWidth()) {
                content()
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

/** Include row + exclude row for one option section (rating / warnings / categories). */
@Composable
private fun IncExSection(
    items: List<FilterOption>,
    included: (Int) -> Boolean,
    excluded: (Int) -> Boolean,
    onToggleInclude: (Int) -> Unit,
    onToggleExclude: (Int) -> Unit,
) {
    Text("Incluir", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
    Spacer(Modifier.height(4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { opt ->
            FilterChip(
                selected = included(opt.id),
                onClick = { onToggleInclude(opt.id) },
                label = { Text(opt.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    Text("Excluir", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
    Spacer(Modifier.height(4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { opt ->
            FilterChip(
                selected = excluded(opt.id),
                onClick = { onToggleExclude(opt.id) },
                label = { Text(opt.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/** A suggested tag with two explicit affordances: + include / − exclude. */
@Composable
private fun TagIncludeExcludeChip(
    label: String,
    count: Int,
    included: Boolean,
    excluded: Boolean,
    onInclude: () -> Unit,
    onExclude: () -> Unit,
) {
    val suffix = if (count > 0) " ($count)" else ""
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (included) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
            contentColor = if (included) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onClick = onInclude,
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Add, contentDescription = "Incluir", modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text(
                    (if (included) "✓ " else "") + label + suffix,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (excluded) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
            contentColor = if (excluded) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onClick = onExclude,
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Remove, contentDescription = "Excluir", modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text(
                    (if (excluded) "✗ " else "") + label + suffix,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---- Facet <-> SearchFilters helpers ---------------------------------------

private fun facetIncluded(f: SearchFilters, kind: FacetKind, id: Long): Boolean = when (kind) {
    FacetKind.FANDOM -> id in f.fandomIds
    FacetKind.CHARACTER -> id in f.characterIds
    FacetKind.RELATIONSHIP -> id in f.relationshipIds
    FacetKind.FREEFORM -> id in f.freeformIds
    else -> false
}

private fun facetExcluded(f: SearchFilters, kind: FacetKind, id: Long): Boolean = when (kind) {
    FacetKind.FANDOM -> id in f.excludeFandomIds
    FacetKind.CHARACTER -> id in f.excludeCharacterIds
    FacetKind.RELATIONSHIP -> id in f.excludeRelationshipIds
    FacetKind.FREEFORM -> id in f.excludeFreeformIds
    else -> false
}

private fun toggleFacet(f: SearchFilters, kind: FacetKind, id: Long, include: Boolean): SearchFilters = when (kind) {
    FacetKind.FANDOM -> if (include) f.copy(fandomIds = toggleL(f.fandomIds, id)) else f.copy(excludeFandomIds = toggleL(f.excludeFandomIds, id))
    FacetKind.CHARACTER -> if (include) f.copy(characterIds = toggleL(f.characterIds, id)) else f.copy(excludeCharacterIds = toggleL(f.excludeCharacterIds, id))
    FacetKind.RELATIONSHIP -> if (include) f.copy(relationshipIds = toggleL(f.relationshipIds, id)) else f.copy(excludeRelationshipIds = toggleL(f.excludeRelationshipIds, id))
    FacetKind.FREEFORM -> if (include) f.copy(freeformIds = toggleL(f.freeformIds, id)) else f.copy(excludeFreeformIds = toggleL(f.excludeFreeformIds, id))
    else -> f
}

private fun toggleL(set: Set<Long>, id: Long): Set<Long> = if (id in set) set - id else set + id

private fun toggle(set: Set<Int>, id: Int): Set<Int> =
    if (id in set) set - id else set + id

/**
 * One include field per metadata category, backed by the shared
 * [AutocompleteTagField]. The model stores canonical names as a [List], while
 * the picker edits a comma-separated value, so the field keeps its own typed
 * text and only the committed tags live in the filter state.
 */
@Composable
private fun CategoryTagField(
    label: String,
    type: AutocompleteType,
    accent: Color,
    selected: List<String>,
    onSelectedChange: (List<String>) -> Unit,
    container: AppContainer,
) {
    var text by remember { mutableStateOf("") }
    AutocompleteTagField(
        label = label,
        placeholder = "Escribe para buscar…",
        fetchSuggestions = { term -> container.client.autocomplete(type, term) },
        value = text,
        onValueChange = { text = it },
        onSelectSuggestion = { s ->
            onSelectedChange(
                if (selected.any { it.equals(s.name, ignoreCase = true) }) selected else selected + s.name,
            )
            text = ""
        },
        chips = selected,
        onRemoveChip = { i -> onSelectedChange(selected.filterIndexed { j, _ -> j != i }) },
        onSubmit = {
            val t = text.trim()
            if (t.isNotBlank() && selected.none { it.equals(t, ignoreCase = true) }) {
                onSelectedChange(selected + t)
                text = ""
            }
        },
        accent = accent,
        onAccent = Color.White,
        modifier = Modifier.fillMaxWidth(),
    )
}
