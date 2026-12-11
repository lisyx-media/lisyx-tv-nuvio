package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.flow.update

/**
 * Lisyx's Films and Séries pages are the home page limited to one content type,
 * as on Lisyx Desktop. `null` is the full home page.
 */
enum class LisyxHomeType(val apiType: String) { MOVIE("movie"), SERIES("series") }

private const val LISYX_FALLBACK_HERO_SIZE = 8

internal fun LisyxHomeType?.accepts(apiType: String): Boolean =
    this == null || apiType.trim().equals(this.apiType, ignoreCase = true)

internal fun LisyxHomeType?.acceptsRow(row: HomeRow): Boolean = when (row) {
    is HomeRow.Catalog -> accepts(row.row.rawType)
    is HomeRow.PlaceholderCatalog -> accepts(row.apiType)
    // Collections mix both types: they stay on the home page only.
    is HomeRow.CollectionRow -> this == null
}

internal fun LisyxHomeType?.acceptsContinueWatching(item: ContinueWatchingItem): Boolean = when (item) {
    is ContinueWatchingItem.InProgress -> accepts(item.progress.contentType)
    is ContinueWatchingItem.NextUp -> accepts(item.info.contentType)
}

internal data class LisyxFilteredHome(
    val catalogRows: List<CatalogRow>,
    val heroItems: List<MetaPreview>,
    val homeRows: List<HomeRow>,
)

/** Keeps the rows and hero items of [type]; an empty hero falls back to the first titles of its rows. */
internal fun LisyxHomeType?.filterHome(
    catalogRows: List<CatalogRow>,
    heroItems: List<MetaPreview>,
    homeRows: List<HomeRow>,
): LisyxFilteredHome {
    val rows = catalogRows.filter { accepts(it.rawType) }
    // The hero shows the trending titles, as on Lisyx Desktop.
    val hero = heroItems.filter { accepts(it.rawType) }.ifEmpty {
        val trending = rows.filter { it.catalogId == "trending" }.ifEmpty { rows }
        trending.flatMap { it.items }.filter { !it.background.isNullOrBlank() }
            .distinctBy { it.id }.take(LISYX_FALLBACK_HERO_SIZE)
    }
    return LisyxFilteredHome(rows, hero, homeRows.filter { acceptsRow(it) })
}

/** Sets the page's type and shows its part of the whole home at once, with no reload. */
internal fun HomeViewModel.applyLisyxHomeType(type: LisyxHomeType?) {
    val previous = lisyxHomeType.value
    if (previous == type) return
    lisyxHomeType.value = type
    // The page left keeps its focus; the one shown starts where it was, or at the top.
    lisyxFocusByType[previous] = _focusState.value
    _focusState.value = lisyxFocusByType[type] ?: HomeScreenFocusState()
    // The page being left saves its focus as it goes: that must not land on the new page.
    suppressFocusSave = true
    // The backdrop kept for the way back from a title page belongs to the tab left.
    HeroBackdropState.lastDisplayedUrl = null
    // The tab's rows as last built, or none until they are: never the rows of the tab left.
    _modernHomePresentation.value = lisyxPresentationByType[type?.name ?: "home"] ?: ModernHomePresentationState()
    val full = lisyxFullHome ?: return
    val filtered = type.filterHome(full.catalogRows, full.heroItems, full.homeRows)
    _uiState.update { state ->
        state.copy(catalogRows = filtered.catalogRows, heroItems = filtered.heroItems, homeRows = filtered.homeRows)
    }
}

/** The enriched hero titles of the page's type; the whole list is kept for the other tabs. */
internal fun HomeViewModel.lisyxHero(enriched: List<MetaPreview>): List<MetaPreview> {
    val full = lisyxFullHome?.copy(heroItems = enriched)?.also { lisyxFullHome = it }
        ?: return lisyxHomeType.value.let { type -> enriched.filter { type.accepts(it.rawType) } }
    return lisyxHomeType.value.filterHome(full.catalogRows, enriched, full.homeRows).heroItems
}
