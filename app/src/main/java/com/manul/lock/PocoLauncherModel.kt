package com.manul.lock

import org.json.JSONArray
import org.json.JSONObject

/**
 * Original Manul implementation of a full-launcher workspace model.
 *
 * The important invariant is placement, not relative order: every item owns
 * an exact page/row/column/span. Hiding, suspending, scheduling or otherwise
 * restricting an app never deletes or moves its record. The renderer hides
 * it completely and compacts the visible arrangement so no hole, slot or
 * other sign reveals it; when it returns, the untouched record puts it back
 * in the identical cell and the full internal order is restored.
 */
internal enum class PocoItemKind { APP, FOLDER, WIDGET, SHORTCUT, WEB }
internal enum class PocoSurface { HOME, DOCK, FOLDER }

internal data class PocoGridSpec(
    val columns: Int = 4,
    val rows: Int = 6,
    val dockColumns: Int = 5,
) {
    init {
        require(columns in 3..6)
        require(rows in 4..9)
        require(dockColumns in 4..6)
    }
}

internal data class PocoLauncherItem(
    val id: String,
    val kind: PocoItemKind,
    val surface: PocoSurface = PocoSurface.HOME,
    val page: Int = 0,
    val row: Int = 0,
    val column: Int = 0,
    val spanX: Int = 1,
    val spanY: Int = 1,
    val packageName: String? = null,
    val component: String? = null,
    val title: String = "",
    val folderId: String? = null,
    val members: List<String> = emptyList(),
    val widgetId: Int? = null,
    val widgetProvider: String? = null,
    val widgetOptions: String = "",
    val shortcutId: String? = null,
    val url: String? = null,
    val order: Int = 0,
) {
    val occupiedCells: Set<Triple<Int, Int, Int>>
        get() = buildSet {
            for (dy in 0 until spanY) for (dx in 0 until spanX) {
                add(Triple(page, row + dy, column + dx))
            }
        }
}

internal data class PocoLauncherState(
    val grid: PocoGridSpec = PocoGridSpec(),
    val items: List<PocoLauncherItem> = emptyList(),
    val pageCount: Int = 1,
    val defaultPage: Int = 0,
    val initialized: Boolean = false,
) {
    fun item(id: String): PocoLauncherItem? = items.firstOrNull { it.id == id }

    fun homePage(page: Int): List<PocoLauncherItem> = items.filter {
        it.surface == PocoSurface.HOME && it.page == page
    }.sortedWith(compareBy<PocoLauncherItem> { it.row }.thenBy { it.column }.thenBy { it.order })

    fun dockItems(): List<PocoLauncherItem> = items.filter { it.surface == PocoSurface.DOCK }
        .sortedWith(compareBy<PocoLauncherItem> { it.column }.thenBy { it.order })

    fun folderItems(folderId: String): List<PocoLauncherItem> = items.filter {
        it.surface == PocoSurface.FOLDER && it.folderId == folderId
    }.sortedWith(compareBy<PocoLauncherItem> { it.row }.thenBy { it.column }.thenBy { it.order })
}

internal object PocoLauncherModel {
    fun canPlace(
        state: PocoLauncherState,
        candidate: PocoLauncherItem,
        ignoreId: String? = candidate.id,
    ): Boolean {
        if (candidate.page < 0 || candidate.row < 0 || candidate.column < 0) return false
        if (candidate.spanX < 1 || candidate.spanY < 1) return false
        val maxColumns = when (candidate.surface) {
            PocoSurface.HOME -> state.grid.columns
            PocoSurface.DOCK -> state.grid.dockColumns
            PocoSurface.FOLDER -> 4
        }
        val maxRows = when (candidate.surface) {
            PocoSurface.HOME -> state.grid.rows
            PocoSurface.DOCK -> 1
            PocoSurface.FOLDER -> 6
        }
        if (candidate.column + candidate.spanX > maxColumns) return false
        if (candidate.row + candidate.spanY > maxRows) return false
        val cells = candidate.occupiedCells
        return state.items.none { other ->
            other.id != ignoreId &&
                other.surface == candidate.surface &&
                (candidate.surface != PocoSurface.FOLDER || other.folderId == candidate.folderId) &&
                other.occupiedCells.any { it in cells }
        }
    }

    fun firstFreeCell(
        state: PocoLauncherState,
        surface: PocoSurface = PocoSurface.HOME,
        spanX: Int = 1,
        spanY: Int = 1,
        folderId: String? = null,
        preferredPage: Int = state.defaultPage,
    ): Triple<Int, Int, Int>? {
        val pages = if (surface == PocoSurface.HOME) {
            (preferredPage until maxOf(state.pageCount, preferredPage + 1)).toList() +
                (0 until preferredPage).toList() + listOf(maxOf(state.pageCount, preferredPage + 1))
        } else listOf(0)
        val rows = when (surface) {
            PocoSurface.HOME -> state.grid.rows
            PocoSurface.DOCK -> 1
            PocoSurface.FOLDER -> 6
        }
        val columns = when (surface) {
            PocoSurface.HOME -> state.grid.columns
            PocoSurface.DOCK -> state.grid.dockColumns
            PocoSurface.FOLDER -> 4
        }
        for (page in pages) for (row in 0..rows - spanY) for (column in 0..columns - spanX) {
            val probe = PocoLauncherItem(
                id = "__probe__", kind = PocoItemKind.APP, surface = surface,
                page = page, row = row, column = column, spanX = spanX, spanY = spanY,
                folderId = folderId,
            )
            if (canPlace(state, probe, ignoreId = null)) return Triple(page, row, column)
        }
        return null
    }

    fun add(state: PocoLauncherState, item: PocoLauncherItem): PocoLauncherState? {
        if (state.item(item.id) != null || !canPlace(state, item, ignoreId = null)) return null
        return state.copy(
            items = state.items + item,
            pageCount = maxOf(state.pageCount, if (item.surface == PocoSurface.HOME) item.page + 1 else 1),
            initialized = true,
        )
    }

    fun addAtFirstFree(
        state: PocoLauncherState,
        item: PocoLauncherItem,
    ): PocoLauncherState? {
        val cell = firstFreeCell(
            state, item.surface, item.spanX, item.spanY, item.folderId,
            preferredPage = if (item.surface == PocoSurface.HOME) item.page else 0,
        ) ?: return null
        return add(state, item.copy(page = cell.first, row = cell.second, column = cell.third))
    }

    fun move(
        state: PocoLauncherState,
        id: String,
        page: Int,
        row: Int,
        column: Int,
        surface: PocoSurface? = null,
        folderId: String? = null,
    ): PocoLauncherState? {
        val current = state.item(id) ?: return null
        val moved = current.copy(
            page = page, row = row, column = column,
            surface = surface ?: current.surface,
            folderId = if ((surface ?: current.surface) == PocoSurface.FOLDER) folderId else null,
        )
        if (!canPlace(state, moved)) return null
        return state.copy(
            items = state.items.map { if (it.id == id) moved else it },
            pageCount = maxOf(state.pageCount, if (moved.surface == PocoSurface.HOME) moved.page + 1 else 1),
        )
    }

    /** Swap only when both exact destinations remain valid; otherwise no-op. */
    fun swap(state: PocoLauncherState, firstId: String, secondId: String): PocoLauncherState? {
        val first = state.item(firstId) ?: return null
        val second = state.item(secondId) ?: return null
        if (first.surface == PocoSurface.FOLDER || second.surface == PocoSurface.FOLDER) {
            if (first.folderId != second.folderId) return null
        }
        // Cross-surface swap (Home <-> dock) keeps each exact slot:
        // the dock occupant takes the Home cell and vice versa.
        val movedFirst = first.copy(
            page = second.page, row = second.row, column = second.column,
            surface = second.surface, folderId = second.folderId,
        )
        val movedSecond = second.copy(
            page = first.page, row = first.row, column = first.column,
            surface = first.surface, folderId = first.folderId,
        )
        val without = state.copy(items = state.items.filterNot { it.id == firstId || it.id == secondId })
        if (!canPlace(without, movedFirst, ignoreId = null)) return null
        val withFirst = without.copy(items = without.items + movedFirst)
        if (!canPlace(withFirst, movedSecond, ignoreId = null)) return null
        return state.copy(items = state.items.map {
            when (it.id) {
                firstId -> movedFirst
                secondId -> movedSecond
                else -> it
            }
        })
    }

    fun resize(state: PocoLauncherState, id: String, spanX: Int, spanY: Int): PocoLauncherState? {
        val current = state.item(id) ?: return null
        val resized = current.copy(spanX = spanX.coerceAtLeast(1), spanY = spanY.coerceAtLeast(1))
        if (!canPlace(state, resized)) return null
        return state.copy(items = state.items.map { if (it.id == id) resized else it })
    }

    fun remove(state: PocoLauncherState, id: String): PocoLauncherState {
        val removed = state.item(id) ?: return state
        val items = if (removed.kind == PocoItemKind.FOLDER) {
            // Deleting a folder container must not delete its apps. They
            // return to the drawer catalog; their folder records are removed.
            state.items.filterNot { it.id == id || it.folderId == id }
        } else {
            state.items.filterNot { it.id == id }
        }
        return state.copy(items = items)
    }

    /**
     * Reorder only the visible 1x1 Home items on one page while other
     * items are hidden/blocked. The visible items keep the exact set of
     * logical cells they already owned (sorted), reassigned in the new
     * order, so hidden records and their cells are never touched and
     * unhiding restores the full internal arrangement exactly.
     */
    fun reorderVisibleHome(
        state: PocoLauncherState,
        page: Int,
        orderedVisibleIds: List<String>,
    ): PocoLauncherState? {
        val visible = orderedVisibleIds.mapNotNull { state.item(it) }
        if (visible.size != orderedVisibleIds.size) return null
        if (visible.any { it.surface != PocoSurface.HOME || it.page != page ||
                it.spanX != 1 || it.spanY != 1 }) return null
        val cells = visible.map { it.row to it.column }.sortedWith(
            compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second },
        )
        val reassigned = visible.zip(cells).associate { (item, cell) ->
            item.id to item.copy(row = cell.first, column = cell.second)
        }
        return state.copy(items = state.items.map { reassigned[it.id] ?: it })
    }

    /** Dock twin of [reorderVisibleHome]: visible items keep their columns. */
    fun reorderVisibleDock(
        state: PocoLauncherState,
        orderedVisibleIds: List<String>,
    ): PocoLauncherState? {
        val visible = orderedVisibleIds.mapNotNull { state.item(it) }
        if (visible.size != orderedVisibleIds.size) return null
        if (visible.any { it.surface != PocoSurface.DOCK || it.spanX != 1 }) return null
        val columns = visible.map { it.column }.sorted()
        val reassigned = visible.zip(columns).associate { (item, column) ->
            item.id to item.copy(column = column)
        }
        return state.copy(items = state.items.map { reassigned[it.id] ?: it })
    }

    /**
     * Explicit "arrange icons" / shake-to-fill: compact Home items in
     * stable reading order, first-fit, keeping spans and widget ids.
     * This runs only when the user asks; blocking never compacts.
     */
    fun arrangeIcons(state: PocoLauncherState): PocoLauncherState {
        val home = state.items.filter { it.surface == PocoSurface.HOME }
            .sortedWith(compareBy({ it.page }, { it.row }, { it.column }, { it.order }))
        var next = state.copy(
            items = state.items.filterNot { it.surface == PocoSurface.HOME },
            pageCount = 1,
        )
        for (item in home) {
            next = addAtFirstFree(next, item.copy(page = 0, row = 0, column = 0)) ?: next
        }
        return next.copy(defaultPage = state.defaultPage.coerceIn(0, next.pageCount - 1))
    }

    fun rename(state: PocoLauncherState, id: String, title: String): PocoLauncherState =
        state.copy(items = state.items.map { if (it.id == id) it.copy(title = title.trim()) else it })

    /**
     * Change grid dimensions without compacting. Items that no longer fit
     * move, in stable order, to overflow pages; changing back does not guess
     * a new layout for items the user subsequently edited.
     */
    fun changeGrid(state: PocoLauncherState, grid: PocoGridSpec): PocoLauncherState {
        var next = state.copy(grid = grid, items = emptyList(), pageCount = 1)
        val ordered = state.items.sortedWith(
            compareBy<PocoLauncherItem> { it.surface.ordinal }
                .thenBy { it.page }.thenBy { it.row }.thenBy { it.column }.thenBy { it.order },
        )
        for (item in ordered) {
            val clamped = item.copy(
                spanX = minOf(item.spanX, if (item.surface == PocoSurface.DOCK) grid.dockColumns else grid.columns),
                spanY = if (item.surface == PocoSurface.DOCK) 1 else minOf(item.spanY, grid.rows),
                row = if (item.surface == PocoSurface.DOCK) 0 else item.row,
            )
            next = if (canPlace(next, clamped, ignoreId = null)) {
                add(next, clamped) ?: next
            } else {
                addAtFirstFree(next, clamped) ?: next
            }
        }
        return next.copy(defaultPage = state.defaultPage.coerceIn(0, next.pageCount - 1))
    }

    fun seedFromLegacy(
        homeOrder: List<String>,
        homeApps: Set<String>,
        dockApps: List<String>,
        folders: Map<String, Set<String>>,
        webTiles: List<String>,
        widgets: List<Pair<Int, String>>,
        grid: PocoGridSpec = PocoGridSpec(),
    ): PocoLauncherState {
        var state = PocoLauncherState(grid = grid, initialized = true)
        dockApps.distinct().take(grid.dockColumns).forEachIndexed { index, pkg ->
            state = add(
                state,
                PocoLauncherItem(
                    id = "app:$pkg", kind = PocoItemKind.APP, surface = PocoSurface.DOCK,
                    column = index, packageName = pkg, order = index,
                ),
            ) ?: state
        }
        val orderedHome = (homeOrder.filter { it in homeApps } + homeApps.sorted())
            .distinct().filterNot { pkg -> state.items.any { it.packageName == pkg } }
        orderedHome.forEachIndexed { index, pkg ->
            state = addAtFirstFree(
                state,
                PocoLauncherItem(
                    id = "app:$pkg", kind = PocoItemKind.APP,
                    packageName = pkg, order = index,
                ),
            ) ?: state
        }
        folders.entries.sortedBy { it.key.lowercase() }.forEachIndexed { folderIndex, (name, members) ->
            val folderId = "folder:${name.lowercase()}"
            state = addAtFirstFree(
                state,
                PocoLauncherItem(
                    id = folderId, kind = PocoItemKind.FOLDER, title = name,
                    members = members.sorted(), order = 10_000 + folderIndex,
                ),
            ) ?: state
            members.sorted().forEachIndexed { index, pkg ->
                if (state.items.none { it.packageName == pkg }) {
                    state = addAtFirstFree(
                        state,
                        PocoLauncherItem(
                            id = "folder-app:$folderId:$pkg", kind = PocoItemKind.APP,
                            surface = PocoSurface.FOLDER, folderId = folderId,
                            packageName = pkg, order = index,
                        ),
                    ) ?: state
                }
            }
        }
        webTiles.distinct().forEachIndexed { index, url ->
            state = addAtFirstFree(
                state,
                PocoLauncherItem(
                    id = "web:$url", kind = PocoItemKind.WEB, url = url,
                    title = url, order = 20_000 + index,
                ),
            ) ?: state
        }
        widgets.forEachIndexed { index, (widgetId, provider) ->
            state = addAtFirstFree(
                state,
                PocoLauncherItem(
                    id = "widget:$widgetId", kind = PocoItemKind.WIDGET,
                    spanX = minOf(4, grid.columns), spanY = 2,
                    widgetId = widgetId, widgetProvider = provider,
                    packageName = provider.substringBefore('/'),
                    order = 30_000 + index,
                ),
            ) ?: state
        }
        return state
    }

    fun encode(state: PocoLauncherState): String {
        val root = JSONObject()
            .put("version", 1)
            .put("columns", state.grid.columns)
            .put("rows", state.grid.rows)
            .put("dockColumns", state.grid.dockColumns)
            .put("pageCount", state.pageCount)
            .put("defaultPage", state.defaultPage)
            .put("initialized", state.initialized)
        val array = JSONArray()
        state.items.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("kind", item.kind.name)
                    .put("surface", item.surface.name)
                    .put("page", item.page)
                    .put("row", item.row)
                    .put("column", item.column)
                    .put("spanX", item.spanX)
                    .put("spanY", item.spanY)
                    .put("packageName", item.packageName ?: JSONObject.NULL)
                    .put("component", item.component ?: JSONObject.NULL)
                    .put("title", item.title)
                    .put("folderId", item.folderId ?: JSONObject.NULL)
                    .put("members", JSONArray(item.members))
                    .put("widgetId", item.widgetId ?: JSONObject.NULL)
                    .put("widgetProvider", item.widgetProvider ?: JSONObject.NULL)
                    .put("widgetOptions", item.widgetOptions)
                    .put("shortcutId", item.shortcutId ?: JSONObject.NULL)
                    .put("url", item.url ?: JSONObject.NULL)
                    .put("order", item.order),
            )
        }
        return root.put("items", array).toString()
    }

    fun decode(raw: String?): PocoLauncherState? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val grid = PocoGridSpec(
                columns = root.optInt("columns", 4).coerceIn(3, 6),
                rows = root.optInt("rows", 6).coerceIn(4, 9),
                dockColumns = root.optInt("dockColumns", 5).coerceIn(4, 6),
            )
            val array = root.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (index in 0 until array.length()) {
                    val obj = array.optJSONObject(index) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val kind = runCatching { PocoItemKind.valueOf(obj.optString("kind")) }
                        .getOrDefault(PocoItemKind.APP)
                    val surface = runCatching { PocoSurface.valueOf(obj.optString("surface")) }
                        .getOrDefault(PocoSurface.HOME)
                    val membersArray = obj.optJSONArray("members") ?: JSONArray()
                    add(
                        PocoLauncherItem(
                            id = id,
                            kind = kind,
                            surface = surface,
                            page = obj.optInt("page", 0).coerceAtLeast(0),
                            row = obj.optInt("row", 0).coerceAtLeast(0),
                            column = obj.optInt("column", 0).coerceAtLeast(0),
                            spanX = obj.optInt("spanX", 1).coerceAtLeast(1),
                            spanY = obj.optInt("spanY", 1).coerceAtLeast(1),
                            packageName = obj.optString("packageName").takeIf { it.isNotBlank() && it != "null" },
                            component = obj.optString("component").takeIf { it.isNotBlank() && it != "null" },
                            title = obj.optString("title"),
                            folderId = obj.optString("folderId").takeIf { it.isNotBlank() && it != "null" },
                            members = List(membersArray.length()) { membersArray.optString(it) }
                                .filter { it.isNotBlank() },
                            widgetId = if (obj.has("widgetId") && !obj.isNull("widgetId")) obj.optInt("widgetId") else null,
                            widgetProvider = obj.optString("widgetProvider").takeIf { it.isNotBlank() && it != "null" },
                            widgetOptions = obj.optString("widgetOptions"),
                            shortcutId = obj.optString("shortcutId").takeIf { it.isNotBlank() && it != "null" },
                            url = obj.optString("url").takeIf { it.isNotBlank() && it != "null" },
                            order = obj.optInt("order", index),
                        ),
                    )
                }
            }.distinctBy { it.id }
            // Repair only impossible overlaps/corruption. Valid records,
            // including records for currently hidden or uninstalled apps,
            // are preserved exactly.
            var repaired = PocoLauncherState(
                grid = grid,
                pageCount = root.optInt("pageCount", 1).coerceAtLeast(1),
                defaultPage = root.optInt("defaultPage", 0).coerceAtLeast(0),
                initialized = root.optBoolean("initialized", true),
            )
            items.sortedBy { it.order }.forEach { item ->
                repaired = if (canPlace(repaired, item, ignoreId = null)) {
                    add(repaired, item) ?: repaired
                } else {
                    addAtFirstFree(repaired, item) ?: repaired
                }
            }
            repaired.copy(
                pageCount = maxOf(repaired.pageCount, root.optInt("pageCount", 1).coerceAtLeast(1)),
                defaultPage = root.optInt("defaultPage", 0)
                    .coerceIn(0, maxOf(0, repaired.pageCount - 1)),
            )
        }.getOrNull()
    }
}

/** A display-only placement. It never replaces the stored logical cell. */
internal data class PocoPlacement(
    val itemId: String,
    val page: Int,
    val row: Int,
    val column: Int,
    val spanX: Int,
    val spanY: Int,
)

internal data class PocoDisplayLayout(
    val columns: Int,
    val rows: Int,
    val pageCount: Int,
    val placements: Map<String, PocoPlacement>,
    val displayPageLogicalPages: List<Int>,
)

/**
 * Responsive grid sizing. The user's preferred grid is the ceiling on a
 * phone; a narrow/short screen reduces it, while a tablet can use the extra
 * space. Returning to the previous size therefore restores the old layout.
 */
internal fun pocoAdaptiveGrid(
    widthDp: Int,
    availableHeightDp: Int,
    preferredColumns: Int,
    preferredRows: Int,
    auto: Boolean,
): Pair<Int, Int> {
    val prefColumns = preferredColumns.coerceIn(3, 6)
    val prefRows = preferredRows.coerceIn(4, 9)
    if (!auto) return prefColumns to prefRows
    val maxColumnsByWidth = (widthDp / 78).coerceIn(3, 6)
    val columns = when {
        widthDp >= 840 -> 6
        widthDp >= 600 -> maxOf(prefColumns, 5).coerceAtMost(maxColumnsByWidth.coerceAtLeast(5))
        else -> minOf(prefColumns, maxColumnsByWidth)
    }.coerceIn(3, 6)
    val maxRowsByHeight = (availableHeightDp / 86).coerceIn(4, 9)
    val rows = when {
        availableHeightDp >= 900 -> maxOf(prefRows, 8)
        availableHeightDp >= 760 -> maxOf(prefRows, 7)
        else -> minOf(prefRows, maxRowsByHeight)
    }.coerceIn(4, 9)
    return columns to rows
}

/**
 * Maps logical cells to the current screen without mutating [state].
 * Exact-fitting items are placed first. Overflow items then spill, in a
 * stable row/column/order sequence, to continuation pages. A widget span is
 * clamped only for display; its stored span and id remain untouched.
 */
internal fun pocoDisplayLayout(
    state: PocoLauncherState,
    columns: Int,
    rows: Int,
    hiddenItemIds: Set<String> = emptySet(),
): PocoDisplayLayout {
    val displayColumns = columns.coerceIn(3, 6)
    val displayRows = rows.coerceIn(4, 9)
    val placements = linkedMapOf<String, PocoPlacement>()
    val logicalPages = mutableListOf<Int>()
    val occupied = mutableListOf<MutableSet<Pair<Int, Int>>>()

    fun ensurePage(displayPage: Int, logicalPage: Int) {
        while (occupied.size <= displayPage) {
            occupied += mutableSetOf<Pair<Int, Int>>()
            logicalPages += logicalPage
        }
    }
    fun cells(row: Int, column: Int, spanX: Int, spanY: Int): List<Pair<Int, Int>> =
        buildList {
            for (dy in 0 until spanY) for (dx in 0 until spanX) {
                add((row + dy) to (column + dx))
            }
        }
    fun free(displayPage: Int, row: Int, column: Int, spanX: Int, spanY: Int): Boolean {
        if (row < 0 || column < 0 || row + spanY > displayRows ||
            column + spanX > displayColumns
        ) return false
        return cells(row, column, spanX, spanY).none { it in occupied[displayPage] }
    }
    fun place(item: PocoLauncherItem, displayPage: Int, row: Int, column: Int) {
        val spanX = minOf(item.spanX, displayColumns)
        val spanY = minOf(item.spanY, displayRows)
        placements[item.id] = PocoPlacement(item.id, displayPage, row, column, spanX, spanY)
        occupied[displayPage] += cells(row, column, spanX, spanY)
    }

    var nextDisplayPage = 0
    for (logicalPage in 0 until maxOf(1, state.pageCount)) {
        val firstDisplayPage = nextDisplayPage
        ensurePage(firstDisplayPage, logicalPage)
        val allItems = state.homePage(logicalPage)
        val items = allItems.filter { it.id !in hiddenItemIds }
        val overflow = mutableListOf<PocoLauncherItem>()
        if (items.size != allItems.size) {
            // Something on this page is hidden/blocked: compact the
            // visible items in their internal order, first-fit, so the
            // arrangement shows no hole or slot that reveals a hidden
            // app. Stored cells are untouched; unhiding restores the
            // exact arrangement. Overflow spills to continuation pages.
            var compactLastPage = firstDisplayPage
            for (item in items) {
                val spanX = minOf(item.spanX, displayColumns)
                val spanY = minOf(item.spanY, displayRows)
                var placed = false
                var displayPage = firstDisplayPage
                while (!placed) {
                    ensurePage(displayPage, logicalPage)
                    var found: Pair<Int, Int>? = null
                    for (row in 0..displayRows - spanY) {
                        for (column in 0..displayColumns - spanX) {
                            if (free(displayPage, row, column, spanX, spanY)) {
                                found = row to column
                                break
                            }
                        }
                        if (found != null) break
                    }
                    if (found != null) {
                        place(item, displayPage, found.first, found.second)
                        compactLastPage = maxOf(compactLastPage, displayPage)
                        placed = true
                    } else {
                        displayPage++
                    }
                }
            }
            nextDisplayPage = compactLastPage + 1
            continue
        }
        // Pass 1: preserve every exact cell that fits on this screen.
        for (item in items) {
            val spanX = minOf(item.spanX, displayColumns)
            val spanY = minOf(item.spanY, displayRows)
            if (free(firstDisplayPage, item.row, item.column, spanX, spanY)) {
                place(item, firstDisplayPage, item.row, item.column)
            } else {
                overflow += item
            }
        }
        // Pass 2: deterministic spill to free cells / continuation pages.
        var lastUsedPage = firstDisplayPage
        for (item in overflow) {
            val spanX = minOf(item.spanX, displayColumns)
            val spanY = minOf(item.spanY, displayRows)
            var placed = false
            var displayPage = firstDisplayPage
            while (!placed) {
                ensurePage(displayPage, logicalPage)
                var found: Pair<Int, Int>? = null
                for (row in 0..displayRows - spanY) {
                    for (column in 0..displayColumns - spanX) {
                        if (free(displayPage, row, column, spanX, spanY)) {
                            found = row to column
                            break
                        }
                    }
                    if (found != null) break
                }
                if (found != null) {
                    place(item, displayPage, found.first, found.second)
                    lastUsedPage = maxOf(lastUsedPage, displayPage)
                    placed = true
                } else {
                    displayPage++
                }
            }
        }
        nextDisplayPage = lastUsedPage + 1
    }
    return PocoDisplayLayout(
        columns = displayColumns,
        rows = displayRows,
        pageCount = maxOf(1, logicalPages.size),
        placements = placements,
        displayPageLogicalPages = logicalPages.ifEmpty { listOf(0) },
    )
}
