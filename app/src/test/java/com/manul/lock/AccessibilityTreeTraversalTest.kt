package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityTreeTraversalTest {
    @Test
    fun deepChainIsCappedWithoutRecursion() {
        // 100k-deep chain: recursion would overflow the stack.
        val depth = 100_000
        val visited = mutableListOf<Int>()
        val exited = mutableListOf<Int>()
        boundedDepthFirst(
            root = 0,
            maxDepth = 64,
            maxNodes = 2_500,
            children = { node, _, _ -> if (node < depth) listOf(node + 1) else emptyList() },
            action = { node, _ -> visited += node },
            onExit = { node, _ -> exited += node },
        )
        assertEquals((0..64).toList(), visited)
        assertEquals(visited.reversed(), exited)
    }

    @Test
    fun wideTreeIsCappedByNodeBudget() {
        var visited = 0
        boundedDepthFirst(
            root = 0,
            maxDepth = 64,
            maxNodes = 100,
            children = { node, _, remaining ->
                // Provider honours the remaining budget.
                (1..remaining).map { node * 1000 + it }
            },
            action = { _, _ -> visited++ },
        )
        assertEquals(100, visited)
    }

    @Test
    fun preorderIsPreservedAndExitRunsOnFailure() {
        val tree = mapOf(0 to listOf(1, 2), 1 to listOf(3), 2 to emptyList(), 3 to emptyList())
        val visited = mutableListOf<Int>()
        boundedDepthFirst(
            root = 0,
            maxDepth = 64,
            maxNodes = 100,
            children = { node, _, _ -> tree[node].orEmpty() },
            action = { node, _ -> visited += node },
        )
        assertEquals(listOf(0, 1, 3, 2), visited)

        val exited = mutableListOf<Int>()
        val failure = runCatching {
            boundedDepthFirst(
                root = 0,
                maxDepth = 64,
                maxNodes = 100,
                children = { node, _, _ -> tree[node].orEmpty() },
                action = { node, _ -> if (node == 3) error("boom") },
                onExit = { node, _ -> exited += node },
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        // Every entered node (0, 1, 3) got its exit/recycle callback.
        assertEquals(listOf(3, 1, 0), exited)
    }
}
