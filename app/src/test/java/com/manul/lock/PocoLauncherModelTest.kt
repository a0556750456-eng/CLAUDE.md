package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocoLauncherModelTest {
    private fun app(id: String, page: Int, row: Int, column: Int) = PocoLauncherItem(
        id = "app:$id", kind = PocoItemKind.APP, page = page, row = row,
        column = column, packageName = id,
    )

    @Test fun blockedItemKeepsExactCellAndDisplayCompactsWithoutHole() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 2)
        state = PocoLauncherModel.add(state, app("a", 1, 2, 3))!!
        state = PocoLauncherModel.add(state, app("b", 1, 2, 2))!!
        // Restriction is a render state, never a model mutation.
        val blocked = setOf("a")
        val visible = state.homePage(1).filter { it.packageName !in blocked }
        assertEquals(listOf("b"), visible.map { it.packageName })
        // Display compacts: b shows at the first cell, no hole for a,
        // and a is not placed at all.
        val layout = pocoDisplayLayout(state, 4, 6, hiddenItemIds = setOf("app:a"))
        assertNull(layout.placements["app:a"])
        assertEquals(0, layout.placements["app:b"]!!.row)
        assertEquals(0, layout.placements["app:b"]!!.column)
        // Unhiding restores the exact internal arrangement.
        val restored = pocoDisplayLayout(state, 4, 6)
        assertEquals(3, restored.placements["app:a"]!!.column)
        assertEquals(2, restored.placements["app:b"]!!.column)
        assertEquals(Triple(1, 2, 3), state.item("app:a")!!.let { Triple(it.page, it.row, it.column) })
        assertEquals(Triple(1, 2, 2), state.item("app:b")!!.let { Triple(it.page, it.row, it.column) })
    }

    @Test fun widgetKeepsIdSpanAndCellThroughEncodeDecode() {
        val widget = PocoLauncherItem(
            id = "widget:42", kind = PocoItemKind.WIDGET, page = 1, row = 1,
            column = 0, spanX = 4, spanY = 2, widgetId = 42,
            widgetProvider = "com.example/.Widget", packageName = "com.example",
        )
        val state = PocoLauncherModel.add(PocoLauncherState(pageCount = 2), widget)!!
        val decoded = PocoLauncherModel.decode(PocoLauncherModel.encode(state))!!
        assertEquals(widget, decoded.item("widget:42"))
        assertEquals(2, decoded.pageCount)
    }

    @Test fun overlapAndOutOfBoundsAreRejected() {
        val state = PocoLauncherModel.add(PocoLauncherState(), app("a", 0, 0, 0))!!
        assertNull(PocoLauncherModel.add(state, app("b", 0, 0, 0)))
        assertNull(PocoLauncherModel.add(state, app("c", 0, 0, 4)))
        assertNull(PocoLauncherModel.move(state, "app:a", 0, 6, 0))
    }

    @Test fun swapAndResizeAreExact() {
        var state = PocoLauncherState()
        state = PocoLauncherModel.add(state, app("a", 0, 0, 0))!!
        state = PocoLauncherModel.add(state, app("b", 0, 0, 1))!!
        state = PocoLauncherModel.swap(state, "app:a", "app:b")!!
        assertEquals(1, state.item("app:a")!!.column)
        assertEquals(0, state.item("app:b")!!.column)
        // a is at column 1 after the swap: 4 wide exceeds the grid,
        // 2 wide fits exactly beside b at column 0.
        assertNull(PocoLauncherModel.resize(state, "app:a", 4, 1))
        state = PocoLauncherModel.resize(state, "app:a", 2, 1)!!
        assertEquals(2, state.item("app:a")!!.spanX)
        assertEquals(0, state.item("app:b")!!.column)
    }

    @Test fun drawerOnlyAppIsNotSeededToHome() {
        val state = PocoLauncherModel.seedFromLegacy(
            homeOrder = listOf("home", "drawer"),
            homeApps = setOf("home"),
            dockApps = emptyList(),
            folders = emptyMap(),
            webTiles = emptyList(),
            widgets = emptyList(),
        )
        assertNotNull(state.item("app:home"))
        assertNull(state.item("app:drawer"))
    }

    @Test fun legacySeedPreservesDockFolderWebAndWidget() {
        val state = PocoLauncherModel.seedFromLegacy(
            homeOrder = listOf("home"),
            homeApps = setOf("home"),
            dockApps = listOf("phone"),
            folders = mapOf("Tools" to setOf("calc")),
            webTiles = listOf("https://example.com"),
            widgets = listOf(7 to "com.example/.Clock"),
        )
        assertEquals(PocoSurface.DOCK, state.item("app:phone")!!.surface)
        assertTrue(state.items.any { it.kind == PocoItemKind.FOLDER })
        assertTrue(state.items.any { it.kind == PocoItemKind.WEB })
        assertEquals(7, state.item("widget:7")!!.widgetId)
        assertEquals(4, state.item("widget:7")!!.spanX)
    }

    @Test fun deletingFolderDoesNotCreateHomeApps() {
        val seeded = PocoLauncherModel.seedFromLegacy(
            emptyList(), emptySet(), emptyList(),
            mapOf("Tools" to setOf("calc")), emptyList(), emptyList(),
        )
        val folder = seeded.items.first { it.kind == PocoItemKind.FOLDER }
        val removed = PocoLauncherModel.remove(seeded, folder.id)
        assertTrue(removed.items.none { it.packageName == "calc" })
    }

    @Test fun gridChangeMovesOverflowWithoutOverlap() {
        var state = PocoLauncherState(grid = PocoGridSpec(5, 6))
        repeat(10) { index ->
            state = PocoLauncherModel.addAtFirstFree(state, app("app$index", 0, 0, 0))!!
        }
        val changed = PocoLauncherModel.changeGrid(state, PocoGridSpec(4, 5))
        assertEquals(10, changed.items.size)
        val cells = changed.items.flatMap { it.occupiedCells }
        assertEquals(cells.size, cells.toSet().size)
        assertTrue(changed.items.all { it.column < 4 && it.row < 5 })
    }

    @Test fun adaptiveGridFitsSmallLargeAndTabletScreens() {
        assertEquals(3 to 5, pocoAdaptiveGrid(280, 430, 4, 6, true))
        assertEquals(4 to 6, pocoAdaptiveGrid(360, 610, 4, 6, true))
        assertEquals(5 to 6, pocoAdaptiveGrid(430, 650, 5, 6, true))
        assertEquals(6 to 8, pocoAdaptiveGrid(900, 950, 4, 6, true))
        assertEquals(5 to 7, pocoAdaptiveGrid(320, 500, 5, 7, false))
    }

    @Test fun narrowScreenSpillsAndWideScreenRestoresExactCells() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 1)
        repeat(24) { index ->
            state = PocoLauncherModel.addAtFirstFree(state, app("app$index", 0, 0, 0))!!
        }
        val narrow = pocoDisplayLayout(state, columns = 3, rows = 4)
        assertEquals(2, narrow.pageCount)
        assertEquals(24, narrow.placements.size)
        // The item stored at row 0, column 3 cannot fit a 3-column screen.
        val edge = state.items.first { it.row == 0 && it.column == 3 }
        assertEquals(1, narrow.placements[edge.id]!!.page)
        // Stored logical cells never changed.
        assertEquals(Triple(0, 0, 3), state.item(edge.id)!!.let { Triple(it.page, it.row, it.column) })
        val wide = pocoDisplayLayout(state, columns = 4, rows = 6)
        assertEquals(1, wide.pageCount)
        assertEquals(3, wide.placements[edge.id]!!.column)
        assertEquals(0, wide.placements[edge.id]!!.row)
    }

    @Test fun displayLayoutClampsWidgetSpanWithoutLosingStoredSpan() {
        val widget = PocoLauncherItem(
            id = "widget:9", kind = PocoItemKind.WIDGET, page = 0, row = 0,
            column = 0, spanX = 4, spanY = 2, widgetId = 9,
            widgetProvider = "com.example/.Widget", packageName = "com.example",
        )
        val state = PocoLauncherModel.add(PocoLauncherState(), widget)!!
        val narrow = pocoDisplayLayout(state, columns = 3, rows = 6)
        assertEquals(3, narrow.placements["widget:9"]!!.spanX)
        assertEquals(4, state.item("widget:9")!!.spanX)
        assertEquals(9, state.item("widget:9")!!.widgetId)
    }

    @Test fun displayLayoutNeverOverlapsAcrossScreenSizes() {
        var state = PocoLauncherState(grid = PocoGridSpec(5, 7), pageCount = 2)
        repeat(35) { index ->
            state = PocoLauncherModel.addAtFirstFree(
                state, app("app$index", index / 35, 0, 0),
            ) ?: state
        }
        listOf(3 to 4, 4 to 6, 5 to 6, 6 to 8).forEach { (columns, rows) ->
            val layout = pocoDisplayLayout(state, columns, rows)
            val cells = layout.placements.values.flatMap { placement ->
                buildList {
                    for (dy in 0 until placement.spanY) {
                        for (dx in 0 until placement.spanX) {
                            add(Triple(placement.page, placement.row + dy, placement.column + dx))
                        }
                    }
                }
            }
            assertEquals(cells.size, cells.toSet().size)
            assertTrue(layout.placements.values.all {
                it.column + it.spanX <= columns && it.row + it.spanY <= rows
            })
        }
    }

    @Test fun compactDisplayKeepsInternalOrderAndReorderSkipsHiddenCells() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 1)
        state = PocoLauncherModel.add(state, app("a", 0, 0, 0))!!
        state = PocoLauncherModel.add(state, app("hidden", 0, 0, 1))!!
        state = PocoLauncherModel.add(state, app("b", 0, 0, 2))!!
        state = PocoLauncherModel.add(state, app("c", 0, 1, 0))!!
        val layout = pocoDisplayLayout(state, 4, 6, hiddenItemIds = setOf("app:hidden"))
        // a, b, c compact in internal order with no revealing hole.
        assertEquals(0 to 0, layout.placements["app:a"]!!.let { it.row to it.column })
        assertEquals(0 to 1, layout.placements["app:b"]!!.let { it.row to it.column })
        assertEquals(0 to 2, layout.placements["app:c"]!!.let { it.row to it.column })
        // Reordering visible items reuses only their own logical cells;
        // the hidden cell (0,1) stays reserved for its exact return.
        val reordered = PocoLauncherModel.reorderVisibleHome(
            state, 0, listOf("app:c", "app:a", "app:b"),
        )!!
        assertEquals(0 to 0, reordered.item("app:c")!!.let { it.row to it.column })
        assertEquals(0 to 2, reordered.item("app:a")!!.let { it.row to it.column })
        assertEquals(1 to 0, reordered.item("app:b")!!.let { it.row to it.column })
        assertEquals(0 to 1, reordered.item("app:hidden")!!.let { it.row to it.column })
    }

    @Test fun arrangeIconsCompactsInReadingOrderKeepingWidget() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 2)
        state = PocoLauncherModel.add(state, app("a", 1, 3, 2))!!
        state = PocoLauncherModel.add(state, app("b", 0, 4, 0))!!
        state = PocoLauncherModel.add(state, PocoLauncherItem(
            id = "widget:7", kind = PocoItemKind.WIDGET, page = 1, row = 0,
            column = 0, spanX = 4, spanY = 2, widgetId = 7,
        ))!!
        val arranged = PocoLauncherModel.arrangeIcons(state)
        assertEquals(Triple(0, 0, 0), arranged.item("app:b")!!.let { Triple(it.page, it.row, it.column) })
        assertEquals(7, arranged.item("widget:7")!!.widgetId)
        assertEquals(4, arranged.item("widget:7")!!.spanX)
        assertEquals(1, arranged.pageCount)
    }
}
