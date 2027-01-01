package com.manul.lock

import kotlin.math.roundToInt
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

/**
 * A widget's original (default) span, as its provider declares it.
 * On Android 12+ [targetCellWidth]/[targetCellHeight] are that exact
 * default size in cells and win. Older providers only declare a
 * minimum size in dp, converted with Android's widget sizing formula
 * cells = ceil((dp + 30) / 70) (40dp = 1 cell, 110 = 2, 180 = 3,
 * 250 = 4, 320 = 5). The result is clamped only to the grid itself,
 * never to an arbitrary cap: a 5-wide widget on a 5/6-column Home
 * keeps its original 5 columns instead of being squeezed to 4.
 */
internal fun pocoWidgetDefaultSpan(
    minWidthDp: Int,
    minHeightDp: Int,
    targetCellWidth: Int = 0,
    targetCellHeight: Int = 0,
    maxColumns: Int = Int.MAX_VALUE,
    maxRows: Int = Int.MAX_VALUE,
): Pair<Int, Int> {
    fun cells(dp: Int): Int = if (dp <= 0) 1 else ((dp + 99) / 70).coerceAtLeast(1)
    val spanX = if (targetCellWidth > 0) targetCellWidth else cells(minWidthDp)
    val spanY = if (targetCellHeight > 0) targetCellHeight else cells(minHeightDp)
    return spanX.coerceIn(1, maxColumns.coerceAtLeast(1)) to
        spanY.coerceIn(1, maxRows.coerceAtLeast(1))
}

/**
 * Whole-cell delta for a resize drag: the drag snaps to the nearest
 * cell, so pulling at least half a cell grows/shrinks by one. The
 * handles sit on the physical right/bottom edge (the direction the
 * stored span grows), so a positive drag always means bigger, in
 * Hebrew RTL exactly as in English.
 */
internal fun pocoResizeDeltaCells(
    dragXDp: Float,
    dragYDp: Float,
    cellWidthDp: Float,
    cellHeightDp: Float,
    horizontal: Boolean,
    vertical: Boolean,
): Pair<Int, Int> {
    val dx = if (horizontal && cellWidthDp > 0f) (dragXDp / cellWidthDp).roundToInt() else 0
    val dy = if (vertical && cellHeightDp > 0f) (dragYDp / cellHeightDp).roundToInt() else 0
    return dx to dy
}

/**
 * Physical drag offset in pixels: the dragged icon follows the finger
 * exactly, in Hebrew (RTL) exactly as in English (LTR). Pointer drag
 * amounts are physical (positive x = finger moved right), so they must
 * never be mirrored by layout direction; the drawer therefore applies
 * this with `absoluteOffset`, not the RTL-aware `offset`, which moved
 * the icon opposite the finger in Hebrew.
 */
internal fun pocoPhysicalDragOffsetPx(dragX: Float, dragY: Float): Pair<Int, Int> =
    dragX.roundToInt() to dragY.roundToInt()

/**
 * Folder-icon preview layout: (columns, icons shown, overflow count).
 * Up to nine member icons are shown in a clear 1x1 / 2x2 / 3x3 mini
 * grid sized to fit the folder box; beyond nine, eight icons plus a
 * "+N" cell say exactly how many more are inside, instead of icons
 * overflowing and being clipped half-hidden.
 */
internal fun pocoFolderPreview(memberCount: Int): Triple<Int, Int, Int> = when {
    memberCount <= 0 -> Triple(0, 0, 0)
    memberCount == 1 -> Triple(1, 1, 0)
    memberCount <= 4 -> Triple(2, memberCount, 0)
    memberCount <= 9 -> Triple(3, memberCount, 0)
    else -> Triple(3, 8, memberCount - 8)
}

/**
 * Picks the MAIN system Settings activity from candidates
 * (package to class). Safety & Emergency / SOS sub-screens are never
 * the main Settings screen, whatever order Android returns them in
 * or what a launch intent resolves to on a vendor build.
 */
internal fun chooseMainSettingsComponent(
    candidates: List<Pair<String, String>>,
): Pair<String, String>? {
    fun rejected(className: String): Boolean {
        val c = className.lowercase()
        return "emergency" in c || "safety" in c || ".sos" in c ||
            "sosactivity" in c || "panic" in c
    }
    val usable = candidates.filterNot { rejected(it.second) }
    fun score(candidate: Pair<String, String>): Int {
        val (pkg, cls) = candidate
        val simple = cls.substringAfterLast('.')
        var value = 0
        if (pkg == "com.android.settings") value += 40
        if (pkg.endsWith(".settings")) value += 10
        value += when (simple) {
            "Settings" -> 30
            "MainSettings" -> 28
            "SettingsActivity" -> 26
            "MainSettingsActivity" -> 24
            else -> 0
        }
        if (cls == "$pkg.Settings" || cls == "$pkg.MainSettings") value += 5
        return value
    }
    return usable.maxByOrNull { score(it) }?.takeIf { score(it) > 0 }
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
    /** Hard bounds for stored/restored layouts: a damaged or crafted
     *  backup must never hang Home with a huge page count or item list. */
    const val MAX_PAGE = 99
    const val MAX_ITEMS = 2_000
    const val MAX_LAYOUT_CHARS = 2_000_000

    fun canPlace(
        state: PocoLauncherState,
        candidate: PocoLauncherItem,
        ignoreId: String? = candidate.id,
    ): Boolean {
        if (candidate.page < 0 || candidate.page > MAX_PAGE ||
            candidate.row < 0 || candidate.column < 0
        ) return false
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
        // Compare before adding: a crafted span near Int.MAX_VALUE
        // would overflow the sum and slip past, then occupiedCells
        // would try to build an unbounded cell set.
        if (candidate.spanX > maxColumns || candidate.column > maxColumns - candidate.spanX) return false
        if (candidate.spanY > maxRows || candidate.row > maxRows - candidate.spanY) return false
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
     * Remove one app from a folder. A folder left with a single app
     * cancels itself automatically: that app takes the folder's exact
     * place (same surface, page, row, column and order, as a plain
     * 1x1 app) and the folder record disappears. A folder left empty
     * disappears too. With two or more apps left the folder stays and
     * only its member list is refreshed. The count is of stored
     * members, so a blocked/hidden member still counts and is never
     * revealed or moved by this.
     */
    fun removeFolderMember(state: PocoLauncherState, memberId: String): PocoLauncherState {
        val member = state.item(memberId) ?: return state
        val folderId = member.folderId
        if (member.surface != PocoSurface.FOLDER || folderId == null) {
            return remove(state, memberId)
        }
        val folder = state.item(folderId)
        val withoutMember = state.copy(items = state.items.filterNot { it.id == memberId })
        val remaining = withoutMember.folderItems(folderId)
        return when {
            folder == null || remaining.size >= 2 -> withoutMember.copy(
                items = withoutMember.items.map { item ->
                    if (item.id == folderId) {
                        item.copy(members = remaining.mapNotNull { it.packageName })
                    } else item
                },
            )
            remaining.isEmpty() -> withoutMember.copy(
                items = withoutMember.items.filterNot { it.id == folderId },
            )
            else -> {
                val sole = remaining.single()
                val canonicalId = sole.packageName?.let { "app:$it" }
                    ?.takeIf { id -> withoutMember.items.none { it.id == id } }
                val restored = sole.copy(
                    id = canonicalId ?: sole.id,
                    kind = PocoItemKind.APP,
                    surface = folder.surface,
                    page = folder.page,
                    row = folder.row,
                    column = folder.column,
                    spanX = 1,
                    spanY = 1,
                    folderId = null,
                    members = emptyList(),
                    widgetOptions = "",
                    order = folder.order,
                )
                withoutMember.copy(
                    items = withoutMember.items
                        .filterNot { it.id == folderId || it.id == sole.id } + restored,
                    pageCount = maxOf(
                        withoutMember.pageCount,
                        if (restored.surface == PocoSurface.HOME) restored.page + 1 else 1,
                    ),
                )
            }
        }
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
     * Move an existing item to the DISPLAY cell it was dropped on.
     * With hidden items the display is compacted, so the display cell
     * is not the stored cell: looking the occupant up in stored cells
     * (or reordering a list that includes a widget, which
     * [reorderVisibleHome] rejects) made drops land in the wrong cell
     * or fail outright. Candidates -- swap with the visible occupant,
     * move to a free stored cell (other items untouched), reorder the
     * visible 1x1 sequence around reserved hidden/widget cells -- are
     * each simulated through [pocoDisplayLayout] and the first one
     * that lands exactly on the target display cell wins; otherwise
     * the closest landing is used instead of silently doing nothing.
     * Hidden records are never moved, so unhiding still restores the
     * exact arrangement.
     */
    fun moveHomeItemToDisplayCell(
        state: PocoLauncherState,
        itemId: String,
        logicalPage: Int,
        displayPage: Int,
        hiddenItemIds: Set<String>,
        columns: Int,
        rows: Int,
        targetRow: Int,
        targetColumn: Int,
    ): PocoLauncherState? {
        val item = state.item(itemId) ?: return null
        if (itemId in hiddenItemIds) return null
        val layout = pocoDisplayLayout(state, columns, rows, hiddenItemIds)
        val current = layout.placements[itemId]
        if (current != null && current.page == displayPage &&
            current.row == targetRow && current.column == targetColumn
        ) return state
        val candidates = mutableListOf<PocoLauncherState>()
        val occupant = layout.placements.values.firstOrNull { placement ->
            placement.itemId != itemId && placement.page == displayPage &&
                targetRow in placement.row until placement.row + placement.spanY &&
                targetColumn in placement.column until placement.column + placement.spanX
        }?.let { state.item(it.itemId) }
        if (occupant != null) swap(state, itemId, occupant.id)?.let(candidates::add)
        // Free stored cells on the target page, nearest first.
        val storedCells = (0..state.grid.rows - item.spanY).flatMap { row ->
            (0..state.grid.columns - item.spanX).map { column -> row to column }
        }.sortedBy { (row, column) ->
            kotlin.math.abs(row - targetRow) + kotlin.math.abs(column - targetColumn)
        }
        for ((row, column) in storedCells) {
            move(state, itemId, logicalPage, row, column, PocoSurface.HOME)
                ?.let(candidates::add)
        }
        if (item.surface == PocoSurface.HOME && item.page == logicalPage &&
            item.spanX == 1 && item.spanY == 1
        ) {
            val sequence = visibleHomeSequence(state, layout, logicalPage, hiddenItemIds)
            val without = sequence - itemId
            for (insertAt in 0..without.size) {
                val reordered = without.toMutableList().apply { add(insertAt, itemId) }
                reorderVisibleHome(state, logicalPage, reordered)?.let(candidates::add)
            }
        }
        return bestDisplayCandidate(
            candidates, itemId, displayPage, hiddenItemIds, columns, rows,
            targetRow, targetColumn,
        )
    }

    /**
     * Drawer twin of [moveHomeItemToDisplayCell] for an app that is
     * not on Home yet. Returns null only when the target page has no
     * free stored cell and no visible occupant to spill -- adding
     * there would have to steal a hidden app's reserved cell and
     * break its exact return, so the caller must say so instead of
     * placing the app somewhere else silently.
     */
    fun addHomeItemAtDisplayCell(
        state: PocoLauncherState,
        item: PocoLauncherItem,
        logicalPage: Int,
        displayPage: Int,
        hiddenItemIds: Set<String>,
        columns: Int,
        rows: Int,
        targetRow: Int,
        targetColumn: Int,
    ): PocoLauncherState? {
        if (state.item(item.id) != null) return null
        val layout = pocoDisplayLayout(state, columns, rows, hiddenItemIds)
        val candidates = mutableListOf<PocoLauncherState>()
        val occupant = layout.placements.values.firstOrNull { placement ->
            placement.page == displayPage &&
                targetRow in placement.row until placement.row + placement.spanY &&
                targetColumn in placement.column until placement.column + placement.spanX
        }?.let { state.item(it.itemId) }
        val bases = mutableListOf<PocoLauncherState>()
        if (occupant != null && occupant.surface == PocoSurface.HOME) {
            val free = firstFreeCell(state, PocoSurface.HOME, preferredPage = logicalPage)
            val movedOccupant = free?.let {
                move(state, occupant.id, it.first, it.second, it.third, PocoSurface.HOME)
            }
            if (movedOccupant != null) {
                add(
                    movedOccupant,
                    item.copy(
                        surface = PocoSurface.HOME, page = occupant.page,
                        row = occupant.row, column = occupant.column, folderId = null,
                    ),
                )?.let(bases::add)
            }
        }
        val storedCells = (0..state.grid.rows - item.spanY).flatMap { row ->
            (0..state.grid.columns - item.spanX).map { column -> row to column }
        }.sortedBy { (row, column) ->
            kotlin.math.abs(row - targetRow) + kotlin.math.abs(column - targetColumn)
        }
        for ((row, column) in storedCells) {
            add(
                state,
                item.copy(
                    surface = PocoSurface.HOME, page = logicalPage,
                    row = row, column = column, folderId = null,
                ),
            )?.let(bases::add)
        }
        if (bases.isEmpty()) return null
        candidates += bases
        // Reordering the visible sequence (new item included) around
        // the reserved hidden/widget cells reaches display cells that
        // no single free stored cell maps to under compaction.
        if (item.spanX == 1 && item.spanY == 1) {
            for (base in bases) {
                val baseLayout = pocoDisplayLayout(base, columns, rows, hiddenItemIds)
                val sequence = visibleHomeSequence(base, baseLayout, logicalPage, hiddenItemIds)
                if (item.id !in sequence) continue
                val without = sequence - item.id
                for (insertAt in 0..without.size) {
                    val reordered = without.toMutableList().apply { add(insertAt, item.id) }
                    reorderVisibleHome(base, logicalPage, reordered)?.let(candidates::add)
                }
            }
        }
        return bestDisplayCandidate(
            candidates, item.id, displayPage, hiddenItemIds, columns, rows,
            targetRow, targetColumn,
        )
    }

    /** Visible 1x1 Home ids of one logical page, in display order. */
    private fun visibleHomeSequence(
        state: PocoLauncherState,
        layout: PocoDisplayLayout,
        logicalPage: Int,
        hiddenItemIds: Set<String>,
    ): List<String> = layout.placements.values
        .filter { placement ->
            layout.displayPageLogicalPages.getOrElse(placement.page) { -1 } == logicalPage
        }
        .sortedWith(compareBy({ it.page }, { it.row }, { it.column }))
        .map { it.itemId }
        .filter { id ->
            val item = state.item(id)
            item != null && id !in hiddenItemIds && item.spanX == 1 && item.spanY == 1
        }

    private fun bestDisplayCandidate(
        candidates: List<PocoLauncherState>,
        itemId: String,
        displayPage: Int,
        hiddenItemIds: Set<String>,
        columns: Int,
        rows: Int,
        targetRow: Int,
        targetColumn: Int,
    ): PocoLauncherState? {
        var best: PocoLauncherState? = null
        var bestScore = Int.MAX_VALUE
        for (candidate in candidates) {
            val placement = pocoDisplayLayout(candidate, columns, rows, hiddenItemIds)
                .placements[itemId] ?: continue
            val score = kotlin.math.abs(placement.page - displayPage) * 1_000 +
                kotlin.math.abs(placement.row - targetRow) +
                kotlin.math.abs(placement.column - targetColumn)
            if (score == 0) return candidate
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    /**
     * Dock twin: [targetColumn] is the DISPLAY slot (visible dock
     * items compact around hidden ones), not a stored column.
     */
    fun moveDockItemToDisplayColumn(
        state: PocoLauncherState,
        itemId: String,
        hiddenItemIds: Set<String>,
        targetColumn: Int,
    ): PocoLauncherState? {
        val item = state.item(itemId) ?: return null
        if (itemId in hiddenItemIds) return null
        val candidates = mutableListOf<PocoLauncherState>()
        val visible = state.dockItems().filter { it.id !in hiddenItemIds }
        val dockCompacted = state.dockItems().any { it.id in hiddenItemIds }
        val occupantAtTarget = if (dockCompacted) {
            visible.getOrNull(targetColumn)
        } else {
            state.dockItems().firstOrNull { it.column == targetColumn }
        }
        occupantAtTarget?.takeIf { it.id != itemId }?.let { occupant ->
            swap(state, itemId, occupant.id)?.let(candidates::add)
        }
        for (column in 0 until state.grid.dockColumns) {
            move(state, itemId, 0, 0, column, PocoSurface.DOCK)?.let(candidates::add)
        }
        if (item.surface == PocoSurface.DOCK) {
            val without = visible.map { it.id } - itemId
            for (insertAt in 0..without.size) {
                val reordered = without.toMutableList().apply { add(insertAt, itemId) }
                reorderVisibleDock(state, reordered)?.let(candidates::add)
            }
        }
        return bestDockCandidate(candidates, itemId, hiddenItemIds, targetColumn)
    }

    /** Drawer-to-dock twin of [moveDockItemToDisplayColumn]. */
    fun addDockItemAtDisplayColumn(
        state: PocoLauncherState,
        item: PocoLauncherItem,
        hiddenItemIds: Set<String>,
        targetColumn: Int,
    ): PocoLauncherState? {
        if (state.item(item.id) != null) return null
        val candidates = mutableListOf<PocoLauncherState>()
        val visible = state.dockItems().filter { it.id !in hiddenItemIds }
        val occupant = if (state.dockItems().any { it.id in hiddenItemIds }) {
            visible.getOrNull(targetColumn)
        } else {
            state.dockItems().firstOrNull { it.column == targetColumn }
        }
        val bases = mutableListOf<PocoLauncherState>()
        if (occupant != null) {
            val free = firstFreeCell(state, PocoSurface.HOME)
            val movedOccupant = free?.let {
                move(state, occupant.id, it.first, it.second, it.third, PocoSurface.HOME)
            }
            if (movedOccupant != null) {
                add(
                    movedOccupant,
                    item.copy(
                        surface = PocoSurface.DOCK, page = 0, row = 0,
                        column = occupant.column, folderId = null,
                    ),
                )?.let(bases::add)
            }
        }
        for (column in 0 until state.grid.dockColumns) {
            add(
                state,
                item.copy(
                    surface = PocoSurface.DOCK, page = 0, row = 0,
                    column = column, folderId = null,
                ),
            )?.let(bases::add)
        }
        if (bases.isEmpty()) return null
        candidates += bases
        for (base in bases) {
            val sequence = base.dockItems().filter { it.id !in hiddenItemIds }.map { it.id }
            val without = sequence - item.id
            for (insertAt in 0..without.size) {
                val reordered = without.toMutableList().apply { add(insertAt, item.id) }
                reorderVisibleDock(base, reordered)?.let(candidates::add)
            }
        }
        return bestDockCandidate(candidates, item.id, hiddenItemIds, targetColumn)
    }

    private fun bestDockCandidate(
        candidates: List<PocoLauncherState>,
        itemId: String,
        hiddenItemIds: Set<String>,
        targetColumn: Int,
    ): PocoLauncherState? {
        var best: PocoLauncherState? = null
        var bestScore = Int.MAX_VALUE
        for (candidate in candidates) {
            val dock = candidate.dockItems()
            val placed = dock.firstOrNull { it.id == itemId } ?: continue
            // With a hidden dock item the visible ones compact, so the
            // display slot is the visible index. Without one, gaps are
            // real and the display slot is the stored column itself.
            val displayColumn = if (dock.any { it.id in hiddenItemIds }) {
                dock.filter { it.id !in hiddenItemIds }
                    .indexOfFirst { it.id == itemId }
            } else {
                placed.column
            }
            if (displayColumn < 0) continue
            val score = kotlin.math.abs(displayColumn - targetColumn)
            if (score == 0) return candidate
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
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
            // Never silently drop an item: a widget wider/taller than
            // the current grid is clamped to the grid so it can be
            // placed, and if placement still fails the original
            // record is kept (display spill shows it) instead of
            // vanishing from Home.
            val fitted = item.copy(
                page = 0, row = 0, column = 0,
                spanX = item.spanX.coerceIn(1, state.grid.columns),
                spanY = item.spanY.coerceIn(1, state.grid.rows),
            )
            next = addAtFirstFree(next, fitted)
                ?: next.copy(
                    items = next.items + item,
                    pageCount = maxOf(next.pageCount, item.page + 1),
                )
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
            next = when {
                canPlace(next, clamped, ignoreId = null) -> add(next, clamped) ?: next
                else -> addAtFirstFree(next, clamped)
                    // A dock that shrank (or a full folder) has no
                    // overflow page of its own: the item spills to a
                    // Home page instead of being silently deleted.
                    ?: (if (clamped.surface != PocoSurface.HOME) {
                        addAtFirstFree(
                            next,
                            clamped.copy(
                                surface = PocoSurface.HOME, folderId = null,
                                page = 0, row = 0, column = 0,
                                spanX = clamped.spanX.coerceIn(1, grid.columns),
                                spanY = clamped.spanY.coerceIn(1, grid.rows),
                            ),
                        )
                    } else null)
                    // Last resort: keep the record. Losing an app or
                    // widget silently is worse than a display spill.
                    ?: next.copy(
                        items = next.items + clamped,
                        pageCount = maxOf(
                            next.pageCount,
                            if (clamped.surface == PocoSurface.HOME) clamped.page + 1 else 1,
                        ),
                    )
            }
        }
        // Folder member lists must match the records that actually
        // stayed in each folder (a spilled member is no longer inside).
        val cleaned = next.copy(items = next.items.map { item ->
            if (item.kind == PocoItemKind.FOLDER) {
                item.copy(members = next.folderItems(item.id).mapNotNull { it.packageName })
            } else item
        })
        return cleaned.copy(defaultPage = state.defaultPage.coerceIn(0, cleaned.pageCount - 1))
    }

    /**
     * Delete one Home page. Its items go with it -- including the
     * member records of any folder that sat on the page, which used
     * to survive as orphans and then block re-adding those apps
     * anywhere. Later pages shift down and the default page follows
     * its content. Widget ids on the page are the caller's to delete
     * from the widget host before persisting.
     */
    fun deletePage(state: PocoLauncherState, page: Int): PocoLauncherState {
        if (state.pageCount <= 1 || page !in 0 until state.pageCount) return state
        val deletedFolderIds = state.items
            .filter { it.surface == PocoSurface.HOME && it.page == page && it.kind == PocoItemKind.FOLDER }
            .map { it.id }.toSet()
        val items = state.items.mapNotNull { item ->
            when {
                item.surface == PocoSurface.FOLDER && item.folderId in deletedFolderIds -> null
                item.surface != PocoSurface.HOME -> item
                item.page == page -> null
                item.page > page -> item.copy(page = item.page - 1)
                else -> item
            }
        }
        return state.copy(
            items = items,
            pageCount = maxOf(1, state.pageCount - 1),
            defaultPage = when {
                state.defaultPage > page -> state.defaultPage - 1
                state.defaultPage == page ->
                    page.coerceAtMost(maxOf(0, state.pageCount - 2))
                else -> state.defaultPage
            },
        )
    }

    /**
     * Add apps to a folder, moving them from wherever they are (Home,
     * dock or another folder) instead of silently doing nothing when
     * the app already had a Home record. An app already in this
     * folder, or one that does not fit because the folder is full,
     * keeps its current place. The folder's member list is refreshed
     * from the actual records, and a source folder left with one app
     * cancels itself exactly as in [removeFolderMember].
     */
    fun addAppsToFolder(
        state: PocoLauncherState,
        folderId: String,
        packages: List<String>,
    ): PocoLauncherState {
        if (state.item(folderId)?.kind != PocoItemKind.FOLDER) return state
        var next = state
        for (pkg in packages.distinct()) {
            if (next.folderItems(folderId).any { it.packageName == pkg }) continue
            // Folder capacity first: never evict the app from its
            // current place for a folder it cannot enter.
            if (firstFreeCell(next, PocoSurface.FOLDER, folderId = folderId) == null) continue
            val existing = next.items.firstOrNull {
                it.kind == PocoItemKind.APP && it.packageName == pkg
            }
            val title = existing?.title.orEmpty()
            val order = existing?.order ?: next.items.size
            if (existing != null) {
                next = if (existing.surface == PocoSurface.FOLDER) {
                    removeFolderMember(next, existing.id)
                } else {
                    remove(next, existing.id)
                }
                // Removing the source folder's member may have
                // cancelled that folder and restored its last app;
                // the moved app itself is gone from records now.
                if (next.item(folderId) == null) return next
            }
            next = addAtFirstFree(
                next,
                PocoLauncherItem(
                    id = "folder-app:$folderId:$pkg", kind = PocoItemKind.APP,
                    surface = PocoSurface.FOLDER, folderId = folderId,
                    packageName = pkg, title = title, order = order,
                ),
            ) ?: next
        }
        return next.copy(items = next.items.map { item ->
            if (item.id == folderId) {
                item.copy(members = next.folderItems(folderId).mapNotNull { it.packageName })
            } else item
        })
    }

    fun seedFromLegacy(
        homeOrder: List<String>,
        homeApps: Set<String>,
        dockApps: List<String>,
        folders: Map<String, Set<String>>,
        webTiles: List<String>,
        widgets: List<Pair<Int, String>>,
        grid: PocoGridSpec = PocoGridSpec(),
        // Original provider span per legacy widget id, when known:
        // a migrated widget keeps its own size, not a guessed 4x2.
        widgetSpans: Map<Int, Pair<Int, Int>> = emptyMap(),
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
            val original = widgetSpans[widgetId]
            state = addAtFirstFree(
                state,
                PocoLauncherItem(
                    id = "widget:$widgetId", kind = PocoItemKind.WIDGET,
                    spanX = (original?.first ?: minOf(4, grid.columns))
                        .coerceIn(1, grid.columns),
                    spanY = (original?.second ?: 2).coerceIn(1, grid.rows),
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
        if (raw.isNullOrBlank() || raw.length > MAX_LAYOUT_CHARS) return null
        return runCatching {
            val root = JSONObject(raw)
            val grid = PocoGridSpec(
                columns = root.optInt("columns", 4).coerceIn(3, 6),
                rows = root.optInt("rows", 6).coerceIn(4, 9),
                dockColumns = root.optInt("dockColumns", 5).coerceIn(4, 6),
            )
            val array = root.optJSONArray("items") ?: JSONArray()
            // Bounded counts/sizes: a damaged or crafted backup must
            // not hang or OOM Home (huge pageCount alone used to make
            // the display layout loop over every claimed page).
            require(array.length() <= MAX_ITEMS) { "Layout has too many items." }
            fun bounded(value: String?, max: Int): String? =
                value?.takeIf { it.isNotBlank() && it != "null" }?.take(max)
            val items = buildList {
                for (index in 0 until array.length()) {
                    val obj = array.optJSONObject(index) ?: continue
                    val id = bounded(obj.optString("id"), 300) ?: continue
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
                            page = obj.optInt("page", 0).coerceIn(0, MAX_PAGE),
                            row = obj.optInt("row", 0).coerceIn(0, 20),
                            column = obj.optInt("column", 0).coerceIn(0, 20),
                            spanX = obj.optInt("spanX", 1).coerceIn(1, 6),
                            spanY = obj.optInt("spanY", 1).coerceIn(1, 9),
                            packageName = bounded(obj.optString("packageName"), 300),
                            component = bounded(obj.optString("component"), 500),
                            title = obj.optString("title").orEmpty().take(200),
                            folderId = bounded(obj.optString("folderId"), 300),
                            members = List(minOf(membersArray.length(), 100)) {
                                membersArray.optString(it)
                            }.mapNotNull { bounded(it, 300) }.distinct(),
                            widgetId = if (obj.has("widgetId") && !obj.isNull("widgetId")) obj.optInt("widgetId") else null,
                            widgetProvider = bounded(obj.optString("widgetProvider"), 500),
                            widgetOptions = obj.optString("widgetOptions").orEmpty().take(2_000),
                            shortcutId = bounded(obj.optString("shortcutId"), 500),
                            url = bounded(obj.optString("url"), 2_000),
                            order = obj.optInt("order", index).coerceIn(-100_000, 100_000),
                        ),
                    )
                }
            }.distinctBy { it.id }
            // Repair only impossible overlaps/corruption. Valid records,
            // including records for currently hidden or uninstalled apps,
            // are preserved exactly.
            val claimedPages = root.optInt("pageCount", 1).coerceIn(1, MAX_PAGE + 1)
            var repaired = PocoLauncherState(
                grid = grid,
                pageCount = claimedPages,
                defaultPage = root.optInt("defaultPage", 0).coerceIn(0, MAX_PAGE),
                initialized = root.optBoolean("initialized", true),
            )
            // Folder members whose folder record is gone are orphans:
            // they can never be shown and only block re-adding the app.
            val folderIds = items.filter { it.kind == PocoItemKind.FOLDER }
                .map { it.id }.toSet()
            items.filterNot {
                it.surface == PocoSurface.FOLDER && it.folderId !in folderIds
            }.sortedBy { it.order }.forEach { item ->
                repaired = when {
                    canPlace(repaired, item, ignoreId = null) ->
                        add(repaired, item) ?: repaired
                    else -> addAtFirstFree(repaired, item)
                        ?: (if (item.surface != PocoSurface.HOME) {
                            addAtFirstFree(
                                repaired,
                                item.copy(
                                    surface = PocoSurface.HOME, folderId = null,
                                    page = 0, row = 0, column = 0,
                                    spanX = item.spanX.coerceIn(1, grid.columns),
                                    spanY = item.spanY.coerceIn(1, grid.rows),
                                ),
                            )
                        } else null)
                        // Keep the record rather than losing it; the
                        // display layout spills overlaps safely.
                        ?: repaired.copy(items = repaired.items + item)
                }
            }
            val withMembers = repaired.copy(items = repaired.items.map { item ->
                if (item.kind == PocoItemKind.FOLDER) {
                    item.copy(
                        members = repaired.folderItems(item.id)
                            .mapNotNull { it.packageName },
                    )
                } else item
            })
            withMembers.copy(
                pageCount = maxOf(withMembers.pageCount, claimedPages)
                    .coerceAtMost(MAX_PAGE + 1),
                defaultPage = root.optInt("defaultPage", 0)
                    .coerceIn(0, maxOf(0, withMembers.pageCount - 1)),
            )
        }.onFailure { throw IllegalStateException(it.stackTraceToString()) }.getOrThrow()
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
    // Bounded even if a stored state claims an absurd page count.
    val logicalPageCount = state.pageCount.coerceIn(1, PocoLauncherModel.MAX_PAGE + 1)
    for (logicalPage in 0 until logicalPageCount) {
        val allItems = state.homePage(logicalPage)
        val items = allItems.filter { it.id !in hiddenItemIds }
        if (allItems.isNotEmpty() && items.isEmpty()) {
            // Every item on this page is hidden/blocked: the page
            // itself must not remain as an empty page -- a blank page
            // is a visible hole that reveals something is hidden
            // there. Stored page/items are untouched, so unhiding
            // brings the page back exactly. A genuinely empty page
            // the user created (no items at all) still shows.
            continue
        }
        val firstDisplayPage = nextDisplayPage
        ensurePage(firstDisplayPage, logicalPage)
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
