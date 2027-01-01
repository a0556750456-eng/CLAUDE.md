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
        val state = try {
            PocoLauncherModel.add(PocoLauncherState(pageCount = 2), widget)!!
        } catch (e: Throwable) { throw AddStageFailed(e) }
        val encoded = try {
            PocoLauncherModel.encode(state)
        } catch (e: Throwable) { throw EncodeStageFailed(e) }
        val decoded = PocoLauncherModel.decode(encoded)
            ?: throw DecodeStageFailed(encoded)
        try {
            assertEquals(widget, decoded.item("widget:42"))
            assertEquals(2, decoded.pageCount)
        } catch (e: AssertionError) { throw e }
        catch (e: Throwable) { throw AssertStageFailed(e) }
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

    @Test fun widgetDefaultSpanIsProvidersOriginalSize() {
        // Android 12+ target cells are the exact default and win over
        // the minimum dp; no arbitrary 4x4 cap on a wider grid.
        assertEquals(5 to 3, pocoWidgetDefaultSpan(
            minWidthDp = 250, minHeightDp = 110,
            targetCellWidth = 5, targetCellHeight = 3,
            maxColumns = 6, maxRows = 9,
        ))
        // Pre-31 fallback: Android sizing formula ceil((dp+30)/70).
        assertEquals(1 to 1, pocoWidgetDefaultSpan(40, 40))
        assertEquals(2 to 2, pocoWidgetDefaultSpan(110, 110))
        assertEquals(3 to 2, pocoWidgetDefaultSpan(180, 110))
        assertEquals(4 to 4, pocoWidgetDefaultSpan(250, 250))
        assertEquals(5 to 1, pocoWidgetDefaultSpan(320, 40))
        assertEquals(1 to 1, pocoWidgetDefaultSpan(0, 0))
        // Clamped only to the real grid, never below one cell.
        assertEquals(4 to 6, pocoWidgetDefaultSpan(
            minWidthDp = 390, minHeightDp = 460,
            targetCellWidth = 6, targetCellHeight = 7,
            maxColumns = 4, maxRows = 6,
        ))
    }

    @Test fun resizeDragSnapsToWholeCells() {
        // Half a cell is the snap point; each axis only when dragged.
        assertEquals(0 to 0, pocoResizeDeltaCells(35f, 35f, 90f, 90f, true, true))
        assertEquals(1 to 0, pocoResizeDeltaCells(50f, 200f, 90f, 90f, true, false))
        assertEquals(0 to -1, pocoResizeDeltaCells(200f, -60f, 90f, 90f, false, true))
        assertEquals(-2 to 2, pocoResizeDeltaCells(-170f, 170f, 90f, 90f, true, true))
        // Degenerate cell size never divides by zero.
        assertEquals(0 to 0, pocoResizeDeltaCells(100f, 100f, 0f, 0f, true, true))
    }

    @Test fun dragResizedWidgetSpanSurvivesEncodeDecode() {
        var state = PocoLauncherModel.add(PocoLauncherState(pageCount = 1), PocoLauncherItem(
            id = "widget:5", kind = PocoItemKind.WIDGET, page = 0, row = 0,
            column = 0, spanX = 4, spanY = 2, widgetId = 5,
            widgetProvider = "com.example/.Widget", packageName = "com.example",
        ))!!
        // Two successive drag resizes: the second starts from the
        // first saved size, and both persist through encode/decode.
        state = PocoLauncherModel.resize(state, "widget:5", 2, 3)!!
        state = PocoLauncherModel.resize(state, "widget:5", 3, 3)!!
        val decoded = PocoLauncherModel.decode(PocoLauncherModel.encode(state))!!
        assertEquals(3, decoded.item("widget:5")!!.spanX)
        assertEquals(3, decoded.item("widget:5")!!.spanY)
        assertEquals(5, decoded.item("widget:5")!!.widgetId)
    }

    @Test fun legacySeedKeepsOriginalWidgetSpanWhenKnown() {
        val state = PocoLauncherModel.seedFromLegacy(
            homeOrder = emptyList(), homeApps = emptySet(), dockApps = emptyList(),
            folders = emptyMap(), webTiles = emptyList(),
            widgets = listOf(7 to "com.example/.Clock", 8 to "com.example/.Wide"),
            widgetSpans = mapOf(7 to (2 to 1), 8 to (5 to 2)),
            grid = PocoGridSpec(columns = 5, rows = 6),
        )
        assertEquals(2, state.item("widget:7")!!.spanX)
        assertEquals(1, state.item("widget:7")!!.spanY)
        // Wider than the old guessed 4: kept whole on a 5-column grid.
        assertEquals(5, state.item("widget:8")!!.spanX)
        assertEquals(2, state.item("widget:8")!!.spanY)
    }

    @Test fun drawerDragOffsetIsPhysicalInHebrewAndEnglish() {
        // Finger right/down moves the icon right/down, finger left/up
        // moves it left/up: identical in RTL and LTR, never mirrored.
        assertEquals(120 to 40, pocoPhysicalDragOffsetPx(120f, 40f))
        assertEquals(-120 to -40, pocoPhysicalDragOffsetPx(-120f, -40f))
        assertEquals(0 to 0, pocoPhysicalDragOffsetPx(0f, 0f))
    }

    private fun folderState(
        surface: PocoSurface = PocoSurface.HOME,
        members: List<String> = listOf("a", "b"),
    ): PocoLauncherState {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 2)
        state = PocoLauncherModel.add(state, PocoLauncherItem(
            id = "folder:1", kind = PocoItemKind.FOLDER, surface = surface,
            page = 1, row = if (surface == PocoSurface.DOCK) 0 else 2,
            column = if (surface == PocoSurface.DOCK) 3 else 2,
            spanX = if (surface == PocoSurface.DOCK) 1 else 2,
            spanY = if (surface == PocoSurface.DOCK) 1 else 2, title = "Tools", members = members, order = 7,
        ))!!
        members.forEachIndexed { index, pkg ->
            state = PocoLauncherModel.addAtFirstFree(state, PocoLauncherItem(
                id = "folder-app:folder:1:$pkg", kind = PocoItemKind.APP,
                surface = PocoSurface.FOLDER, folderId = "folder:1",
                packageName = pkg, order = index,
            ))!!
        }
        return state
    }

    @Test fun folderLeftWithOneAppCancelsAndAppTakesFolderPlace() {
        val next = PocoLauncherModel.removeFolderMember(
            folderState(), "folder-app:folder:1:a",
        )
        // Folder gone, removed app gone, sole app exactly where the
        // folder was (page/row/column/order), as a plain 1x1 app.
        assertNull(next.item("folder:1"))
        assertTrue(next.items.none { it.packageName == "a" })
        val sole = next.item("app:b")!!
        assertEquals(PocoSurface.HOME, sole.surface)
        assertEquals(Triple(1, 2, 2), Triple(sole.page, sole.row, sole.column))
        assertEquals(1, sole.spanX)
        assertEquals(1, sole.spanY)
        assertEquals(7, sole.order)
        assertNull(sole.folderId)
        assertTrue(sole.members.isEmpty())
        assertEquals(1, next.items.size)
    }

    @Test fun dockFolderLeftWithOneAppCancelsIntoDockPlace() {
        val next = PocoLauncherModel.removeFolderMember(
            folderState(surface = PocoSurface.DOCK), "folder-app:folder:1:b",
        )
        assertNull(next.item("folder:1"))
        val sole = next.item("app:a")!!
        assertEquals(PocoSurface.DOCK, sole.surface)
        assertEquals(0, sole.row)
        assertEquals(3, sole.column)
        assertEquals(1, next.items.size)
    }

    @Test fun folderWithTwoOrMoreLeftStaysAndEmptyFolderDisappears() {
        val three = folderState(members = listOf("a", "b", "c"))
        val two = PocoLauncherModel.removeFolderMember(three, "folder-app:folder:1:a")
        assertEquals(listOf("b", "c"), two.item("folder:1")!!.members)
        assertEquals(
            listOf("b", "c"),
            two.folderItems("folder:1").map { it.packageName },
        )
        // Removing the last member of a one-app folder leaves nothing.
        val empty = PocoLauncherModel.removeFolderMember(
            folderState(members = listOf("a")), "folder-app:folder:1:a",
        )
        assertTrue(empty.items.isEmpty())
        // Unknown member is a no-op.
        assertEquals(three, PocoLauncherModel.removeFolderMember(three, "nope"))
    }

    @Test fun folderPreviewShowsAllUpToNineAndCountsOverflow() {
        assertEquals(Triple(0, 0, 0), pocoFolderPreview(0))
        assertEquals(Triple(1, 1, 0), pocoFolderPreview(1))
        assertEquals(Triple(2, 4, 0), pocoFolderPreview(4))
        assertEquals(Triple(3, 9, 0), pocoFolderPreview(9))
        assertEquals(Triple(3, 8, 4), pocoFolderPreview(12))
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

    @Test fun exactSlotEverywhereHomeDockAndDrawerAdd() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6, dockColumns = 5), pageCount = 1)
        state = PocoLauncherModel.add(state, app("a", 0, 0, 0))!!
        // Far drag inside the page lands in that exact cell.
        state = PocoLauncherModel.move(state, "app:a", 0, 5, 3)!!
        assertEquals(Triple(0, 5, 3), state.item("app:a")!!.let { Triple(it.page, it.row, it.column) })
        // Home -> rightmost dock slot stays rightmost, gaps included.
        state = PocoLauncherModel.move(state, "app:a", 0, 0, 4, PocoSurface.DOCK)!!
        assertEquals(PocoSurface.DOCK, state.item("app:a")!!.surface)
        assertEquals(4, state.item("app:a")!!.column)
        // Dock -> exact Home cell.
        state = PocoLauncherModel.move(state, "app:a", 0, 3, 2, PocoSurface.HOME)!!
        assertEquals(Triple(0, 3, 2), state.item("app:a")!!.let { Triple(it.page, it.row, it.column) })
        // Drawer add at the exact dropped slot, not first-free.
        state = PocoLauncherModel.add(state, app("b", 0, 4, 1))!!
        assertEquals(Triple(0, 4, 1), state.item("app:b")!!.let { Triple(it.page, it.row, it.column) })
        val dockAdd = PocoLauncherItem(
            id = "app:c", kind = PocoItemKind.APP, surface = PocoSurface.DOCK,
            column = 3, packageName = "c",
        )
        state = PocoLauncherModel.add(state, dockAdd)!!
        assertEquals(3, state.item("app:c")!!.column)
        // Swap keeps both exact slots across surfaces.
        state = PocoLauncherModel.swap(state, "app:a", "app:c")!!
        assertEquals(PocoSurface.DOCK, state.item("app:a")!!.surface)
        assertEquals(3, state.item("app:a")!!.column)
        assertEquals(Triple(0, 3, 2), state.item("app:c")!!.let { Triple(it.page, it.row, it.column) })
    }

    @Test
    fun mainSettingsNeverSafetyEmergency() {
        // Emergency alias first, as vendor launch intents return it.
        assertEquals(
            "com.android.settings" to "com.android.settings.Settings",
            chooseMainSettingsComponent(
                listOf(
                    "com.android.settings" to
                        "com.android.settings.emergency.SafetyEmergencyActivity",
                    "com.android.settings" to "com.android.settings.Settings",
                ),
            ),
        )
        assertEquals(
            "com.android.settings" to "com.android.settings.MainSettings",
            chooseMainSettingsComponent(
                listOf(
                    "com.android.emergency" to "com.android.emergency.EmergencyActivity",
                    "com.android.settings" to "com.android.settings.MainSettings",
                ),
            ),
        )
        assertEquals(
            null,
            chooseMainSettingsComponent(
                listOf(
                    "com.android.settings" to
                        "com.android.settings.safety.SafetyActivity",
                ),
            ),
        )
    }

    @Test fun deletePageRemovesFolderMembersAndShiftsDefault() {
        var state = PocoLauncherState(pageCount = 3, defaultPage = 2)
        state = PocoLauncherModel.add(state, app("keep", 2, 0, 0))!!
        val folder = PocoLauncherItem(
            id = "folder:1", kind = PocoItemKind.FOLDER, page = 1, row = 0, column = 0,
            title = "Tools", members = listOf("calc"),
        )
        state = PocoLauncherModel.add(state, folder)!!
        state = PocoLauncherModel.addAtFirstFree(
            state,
            PocoLauncherItem(
                id = "folder-app:folder:1:calc", kind = PocoItemKind.APP,
                surface = PocoSurface.FOLDER, folderId = "folder:1", packageName = "calc",
            ),
        )!!
        val deleted = PocoLauncherModel.deletePage(state, 1)
        assertEquals(2, deleted.pageCount)
        assertEquals(1, deleted.defaultPage)
        assertEquals(1, deleted.item("app:keep")!!.page)
        // No orphan member record left to block re-adding the app.
        assertTrue(deleted.items.none { it.packageName == "calc" })
        assertNotNull(PocoLauncherModel.add(deleted, app("calc", 0, 0, 0)))
    }

    @Test fun allHiddenPageDisappearsButEmptyPageStays() {
        var state = PocoLauncherState(pageCount = 3)
        state = PocoLauncherModel.add(state, app("a", 0, 0, 0))!!
        state = PocoLauncherModel.add(state, app("hidden", 1, 0, 0))!!
        state = PocoLauncherModel.add(state, app("b", 2, 0, 0))!!
        val layout = pocoDisplayLayout(state, 4, 6, hiddenItemIds = setOf("app:hidden"))
        assertEquals(2, layout.pageCount)
        assertEquals(listOf(0, 2), layout.displayPageLogicalPages)
        assertEquals(1, layout.placements["app:b"]!!.page)
        // Stored state untouched: unhiding brings the page back.
        assertEquals(3, pocoDisplayLayout(state, 4, 6).pageCount)
        // A genuinely empty user page still shows.
        val withEmpty = state.copy(
            items = state.items.filterNot { it.id == "app:hidden" },
        )
        assertEquals(3, pocoDisplayLayout(withEmpty, 4, 6).pageCount)
    }

    @Test fun gridChangeShrinkingDockSpillsInsteadOfDeleting() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6, dockColumns = 6))
        repeat(6) { index ->
            state = PocoLauncherModel.add(
                state,
                PocoLauncherItem(
                    id = "app:d$index", kind = PocoItemKind.APP,
                    surface = PocoSurface.DOCK, column = index, packageName = "d$index",
                ),
            )!!
        }
        val changed = PocoLauncherModel.changeGrid(state, PocoGridSpec(4, 6, dockColumns = 4))
        assertEquals(6, changed.items.size)
        assertEquals(4, changed.dockItems().size)
        assertEquals(2, changed.items.count { it.surface == PocoSurface.HOME })
    }

    @Test fun arrangeIconsKeepsOversizeWidget() {
        val widget = PocoLauncherItem(
            id = "widget:9", kind = PocoItemKind.WIDGET, spanX = 6, spanY = 9,
            widgetId = 9, widgetProvider = "com.example/.W", packageName = "com.example",
        )
        val state = PocoLauncherState(items = listOf(widget), pageCount = 1)
        val arranged = PocoLauncherModel.arrangeIcons(state)
        assertEquals(1, arranged.items.size)
        assertEquals(4, arranged.item("widget:9")!!.spanX)
        assertEquals(6, arranged.item("widget:9")!!.spanY)
    }

    @Test fun dragWithWidgetAndHiddenLandsAndNeverFails() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 1)
        state = PocoLauncherModel.add(
            state,
            PocoLauncherItem(
                id = "widget:1", kind = PocoItemKind.WIDGET, page = 0, row = 0, column = 0,
                spanX = 2, spanY = 2, widgetId = 1,
                widgetProvider = "com.example/.W", packageName = "com.example",
            ),
        )!!
        state = PocoLauncherModel.add(state, app("hidden", 0, 0, 2))!!
        state = PocoLauncherModel.add(state, app("a", 0, 0, 3))!!
        state = PocoLauncherModel.add(state, app("b", 0, 1, 0))!!
        val hidden = setOf("app:hidden")
        // Display: widget (0,0) 2x2, a (0,2), b (0,3). Dropping b on
        // a's display cell swaps them exactly, widget notwithstanding.
        val moved = PocoLauncherModel.moveHomeItemToDisplayCell(
            state, "app:b", logicalPage = 0, displayPage = 0,
            hiddenItemIds = hidden, columns = 4, rows = 6,
            targetRow = 0, targetColumn = 2,
        )!!
        val layout = pocoDisplayLayout(moved, 4, 6, hidden)
        assertEquals(0, layout.placements["app:b"]!!.row)
        assertEquals(2, layout.placements["app:b"]!!.column)
        // Hidden record untouched for exact return.
        assertEquals(2, moved.item("app:hidden")!!.column)
        // Dragging the widget itself on such a page must not fail.
        assertNotNull(
            PocoLauncherModel.moveHomeItemToDisplayCell(
                state, "widget:1", logicalPage = 0, displayPage = 0,
                hiddenItemIds = hidden, columns = 4, rows = 6,
                targetRow = 2, targetColumn = 0,
            ),
        )
    }

    @Test fun drawerAddLandsInExactDisplayCellWithHidden() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6), pageCount = 1)
        state = PocoLauncherModel.add(state, app("hidden", 0, 0, 0))!!
        state = PocoLauncherModel.add(state, app("a", 0, 0, 1))!!
        state = PocoLauncherModel.add(state, app("b", 0, 0, 2))!!
        val hidden = setOf("app:hidden")
        // Display: a (0,0), b (0,1); drop the new app on (0,2).
        val added = PocoLauncherModel.addHomeItemAtDisplayCell(
            state, app("new", 0, 0, 0), logicalPage = 0, displayPage = 0,
            hiddenItemIds = hidden, columns = 4, rows = 6,
            targetRow = 0, targetColumn = 2,
        )!!
        val layout = pocoDisplayLayout(added, 4, 6, hidden)
        assertEquals(0, layout.placements["app:new"]!!.row)
        assertEquals(2, layout.placements["app:new"]!!.column)
        assertEquals(0, added.item("app:hidden")!!.column)
    }

    @Test fun drawerAddToStoredFullPageWithHiddenIsRefused() {
        var state = PocoLauncherState(grid = PocoGridSpec(3, 4), pageCount = 1)
        repeat(12) { index ->
            state = PocoLauncherModel.addAtFirstFree(state, app("app$index", 0, 0, 0))!!
        }
        // One hidden app leaves a visible empty display cell, but no
        // stored cell is free without stealing the hidden place.
        val added = PocoLauncherModel.addHomeItemAtDisplayCell(
            state, app("new", 0, 0, 0), logicalPage = 0, displayPage = 0,
            hiddenItemIds = setOf("app:app0"), columns = 3, rows = 4,
            targetRow = 3, targetColumn = 2,
        )
        assertNull(added)
    }

    @Test fun dockMoveUsesDisplaySlotWithHidden() {
        var state = PocoLauncherState(grid = PocoGridSpec(4, 6, dockColumns = 5))
        listOf("d0", "hidden", "d2", "d3").forEachIndexed { index, pkg ->
            state = PocoLauncherModel.add(
                state,
                PocoLauncherItem(
                    id = "app:$pkg", kind = PocoItemKind.APP,
                    surface = PocoSurface.DOCK, column = index, packageName = pkg,
                ),
            )!!
        }
        val hidden = setOf("app:hidden")
        val moved = PocoLauncherModel.moveDockItemToDisplayColumn(
            state, "app:d3", hidden, targetColumn = 1,
        )!!
        val visible = moved.dockItems().filter { it.id !in hidden }
        assertEquals(1, visible.indexOfFirst { it.id == "app:d3" })
        assertEquals(1, moved.item("app:hidden")!!.column)
    }

    @Test fun addAppsToFolderMovesFromHome() {
        var state = PocoLauncherState(pageCount = 1)
        state = PocoLauncherModel.add(state, app("calc", 0, 0, 0))!!
        state = PocoLauncherModel.add(
            state,
            PocoLauncherItem(
                id = "folder:1", kind = PocoItemKind.FOLDER, page = 0, row = 0, column = 1,
                title = "Tools",
            ),
        )!!
        val next = PocoLauncherModel.addAppsToFolder(state, "folder:1", listOf("calc"))
        assertEquals(PocoSurface.FOLDER, next.items.single { it.packageName == "calc" }.surface)
        assertEquals(listOf("calc"), next.item("folder:1")!!.members)
        // Already a member: unchanged.
        assertEquals(next, PocoLauncherModel.addAppsToFolder(next, "folder:1", listOf("calc")))
    }

    @Test fun decodeBoundsCraftedLayout() {
        val crafted = """{"columns":4,"rows":6,"dockColumns":5,"pageCount":999999,
            "defaultPage":999999,"initialized":true,"items":[
            {"id":"app:a","kind":"APP","surface":"HOME","page":999999,"row":999999,
             "column":999999,"spanX":999999,"spanY":999999,"packageName":"a","order":0},
            {"id":"folder-app:gone:x","kind":"APP","surface":"FOLDER",
             "folderId":"folder:gone","packageName":"x","order":1}]} """
        val decoded = PocoLauncherModel.decode(crafted)!!
        assertTrue(decoded.pageCount <= PocoLauncherModel.MAX_PAGE + 1)
        assertNotNull(decoded.item("app:a"))
        // Orphan folder member dropped, not kept to block re-adding.
        assertTrue(decoded.items.none { it.packageName == "x" })
        // Oversized input rejected whole.
        assertNull(PocoLauncherModel.decode("x".repeat(PocoLauncherModel.MAX_LAYOUT_CHARS + 1)))
    }
}

class AddStageFailed(cause: Throwable) : RuntimeException("add")
class EncodeStageFailed(cause: Throwable) : RuntimeException("encode")
class DecodeStageFailed(encoded: String) : RuntimeException("decode")

class AssertStageFailed(cause: Throwable) : RuntimeException("assert")
