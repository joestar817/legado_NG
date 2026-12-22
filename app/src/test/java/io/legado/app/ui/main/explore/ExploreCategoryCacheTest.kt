package io.legado.app.ui.main.explore

import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.rule.ExploreKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreCategoryCacheTest {
    private val a = BookSourcePart(bookSourceUrl = "a", lastUpdateTime = 10)
    private val b = BookSourcePart(bookSourceUrl = "b", lastUpdateTime = 11)
    private val edited = a.copy(lastUpdateTime = 20)
    private val reads = mutableListOf<String>()
    private val clears = mutableListOf<String>()
    private val errors = mutableListOf<Throwable>()

    private fun cache(beforeRead: suspend (BookSourcePart) -> Unit = {}) = ExploreCategoryCache(
        read = {
            reads += it.bookSourceUrl
            beforeRead(it)
            listOf(ExploreKind(title = it.lastUpdateTime.toString(), url = "/category"))
        },
        clear = { clears += it.bookSourceUrl },
        onError = { errors.add(it) },
    )

    @Test
    fun sameAddressEditReloadsOnlyExpandedSourceEvenWithEqualRows() = runBlocking {
        val cache = cache()
        cache.load(this, b)
        cache.load(this, a)
        yield()
        val retained = cache.kinds["b"]
        assertEquals(a, edited)
        cache.reconcile(this, listOf(edited, b), "a", unfiltered = true)
        yield()
        assertEquals("20", cache.kinds["a"]?.single()?.title)
        assertSame(retained, cache.kinds["b"])
        cache.reconcile(this, listOf(b, edited.copy(respondTime = 1)), "a", unfiltered = true)
        cache.load(this, b)
        yield()
        assertEquals(listOf("b", "a", "a"), reads)
        assertEquals(listOf("a"), clears)
        assertTrue(cache.loading.isEmpty())
    }

    @Test
    fun collapsedAndFilteredSourcesWaitForNextOpenAndKeepTheirNeighbours() = runBlocking {
        val cache = cache()
        cache.load(this, a)
        cache.load(this, b)
        yield()
        val retained = cache.kinds["b"]
        cache.reconcile(this, listOf(b), "b", unfiltered = false)
        cache.reconcile(this, listOf(edited, b), "b", unfiltered = true)
        yield()
        assertFalse("a" in cache.kinds)
        assertSame(retained, cache.kinds["b"])
        assertEquals(listOf("a", "b"), reads)
        var opened: String? = null
        cache.load(this, edited) { opened = it.single().title }
        yield()
        assertEquals("20", opened)
        assertEquals(listOf("a"), clears)
        cache.reconcile(this, listOf(b), "b", unfiltered = true)
        assertEquals(setOf("b"), cache.kinds.keys)
        assertSame(retained, cache.kinds["b"])
    }

    @Test
    fun lateLoadCannotPublishOrReleaseTheNewRequestsSpinner() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val cache = cache { source ->
            withContext(NonCancellable) {
                if (source.lastUpdateTime == 10L) first.await() else second.await()
            }
        }
        var opened = false
        cache.load(this, a) { opened = true }
        yield()
        cache.reconcile(this, listOf(edited), "a", unfiltered = true)
        yield()
        first.complete(Unit)
        yield()
        assertFalse(opened)
        assertFalse("a" in cache.kinds)
        assertTrue("a" in cache.loading)
        second.complete(Unit)
        yield()
        assertEquals("20", cache.kinds["a"]?.single()?.title)
        assertTrue(cache.loading.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun manualRefreshKeepsOriginalCollapsedBehaviourAndCanRetryAfterFailure() = runBlocking {
        var fail = true
        val cache = cache { if (fail) error("load failed") }
        cache.refresh(this, a) { false }
        yield()
        assertEquals(listOf("a"), clears)
        assertTrue(reads.isEmpty())
        cache.load(this, a)
        yield()
        assertEquals(1, errors.size)
        assertTrue(cache.loading.isEmpty())
        fail = false
        cache.refresh(this, a) { true }
        yield()
        assertEquals("10", cache.kinds["a"]?.single()?.title)
        cache.cancelLoads()
        assertTrue(cache.loading.isEmpty())
    }
}
