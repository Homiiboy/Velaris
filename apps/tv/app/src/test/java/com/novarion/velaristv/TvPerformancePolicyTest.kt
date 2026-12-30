package com.novarion.velaristv

import org.junit.Assert.*
import org.junit.Test

class TvPerformancePolicyTest {
    @Test fun highPriorityAndHiddenRows() {
        val order=TvPerformancePolicy.queryOrder(listOf("resume","action","popular"))
        assertEquals(listOf("latest","resume","recommended","action"),order)
        assertFalse("comedy" in order)
        assertFalse("favorites" in order)
    }
    @Test fun dependenciesDoNotBlockIndependentRows() {
        val order=listOf("topTen","resume","popular","action","movieNight")
        assertEquals(listOf("resume","action"),
            TvPerformancePolicy.readyRows(order,setOf("resume","action"),emptySet()))
        assertEquals(listOf("popular","movieNight"),
            TvPerformancePolicy.readyRows(order,setOf("latest","recommended","resume"),setOf("resume")))
        assertEquals(emptyList<String>(),TvPerformancePolicy.readyRows(order,setOf("latest"),emptySet()))
    }
    @Test fun cacheIsSessionScopedAndExpiresAtBoundary() {
        var now=100L
        val cache=TvHomeCache<List<String>>({now},ttlMs=60)
        val a=TvCatalogSession("http://server-a","user","token-a")
        val b=TvCatalogSession("http://server-b","user","token-a")
        val c=TvCatalogSession("http://server-a","user","token-b")
        cache.put(a.scope,"latest",listOf("title"))
        assertEquals(listOf("title"),cache.get(a.scope,"latest"))
        assertNull(cache.get(b.scope,"latest"))
        assertNull(cache.get(c.scope,"latest"))
        now=159L;assertNotNull(cache.get(a.scope,"latest"))
        now=160L;assertNull(cache.get(a.scope,"latest"))
        assertEquals(64,a.scope.length)
    }
    @Test fun mutableUserDataNeverComesFromCache() {
        val cache=TvHomeCache<List<String>>({1L})
        for(key in listOf("resume","favorites","because","replay")) {
            cache.put("scope",key,listOf("stale"))
            assertNull(cache.get("scope",key))
        }
        cache.put("scope","latest",emptyList())
        assertEquals(emptyList<String>(),cache.get("scope","latest"))
        cache.clear()
        assertNull(cache.get("scope","latest"))
    }
    @Test fun cacheCapacityEvictsLeastRecentlyUsed() {
        val cache=TvHomeCache<String>({1L},capacity=2)
        cache.put("a","latest","a")
        cache.put("a","action","b")
        cache.get("a","latest")
        cache.put("a","scifi","c")
        assertNull(cache.get("a","action"))
        assertEquals("a",cache.get("a","latest"))
    }
    @Test fun viewportPrioritizesVisibleThenNearby() {
        assertEquals(0,TvPerformancePolicy.viewportDistance(10,20,100,100,1920,1080))
        assertEquals(100,TvPerformancePolicy.viewportDistance(2020,20,100,100,1920,1080))
        assertNull(TvPerformancePolicy.viewportDistance(10,2000,100,100,1920,1080))
        assertNull(TvPerformancePolicy.viewportDistance(10,20,0,100,1920,1080))
    }
    @Test fun artworkUsesSizeBucketsAndCapsRequest() {
        assertEquals(320,TvPerformancePolicy.artworkWidth(720,265))
        assertEquals(720,TvPerformancePolicy.artworkWidth(720,1000))
        assertEquals(1920,TvPerformancePolicy.artworkWidth(4000,4000))
        assertEquals(640,TvPerformancePolicy.artworkWidth(640,0))
    }
}
