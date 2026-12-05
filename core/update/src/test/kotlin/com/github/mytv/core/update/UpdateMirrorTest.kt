package com.github.mytv.core.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateMirrorTest {
    private val manifestUrl =
        "https://github.com/mytv-android/myLauncher/releases/latest/download/version.json"
    private val apkUrl =
        "https://github.com/mytv-android/myLauncher/releases/download/1.2.0/myLauncher.apk"

    @Test
    fun prefixAndDirectRoutesBuildUrls() {
        val direct = UpdateMirror("direct", "github.com", "", MirrorKind.PREFIX, TIER_DIRECT)
        val proxy = UpdateMirror("proxy", "proxy", "https://proxy.example/", MirrorKind.PREFIX, TIER_FAST)
        assertEquals(manifestUrl, direct.urlFor(manifestUrl))
        assertEquals("https://proxy.example/$manifestUrl", proxy.urlFor(manifestUrl))
        assertEquals("https://proxy.example/$apkUrl", proxy.urlFor(apkUrl))
    }

    @Test
    fun rawHostRoutesOnlyRewriteRawUrls() {
        val raw = UpdateMirror("raw", "raw", "raw.example", MirrorKind.RAW_HOST, TIER_RAW_ONLY)
        assertEquals(
            "https://raw.example/mytv-android/myLauncher/main/version.json",
            raw.urlFor("https://raw.githubusercontent.com/mytv-android/myLauncher/main/version.json"),
        )
        assertNull(raw.urlFor(manifestUrl))
    }

    @Test
    fun onlyGithubTargetsAreMirrored() {
        assertTrue(UpdateMirrors.isMirrorable(manifestUrl))
        assertTrue(UpdateMirrors.isMirrorable("https://raw.githubusercontent.com/a/b/c.json"))
        assertFalse(UpdateMirrors.isMirrorable("http://192.168.1.5:8080/version.json"))
        assertFalse(UpdateMirrors.isMirrorable("https://gitee.com/mytv-android/my-mirror/raw/master/mirrors.json"))
    }

    @Test
    fun remoteOverridesBuiltInAndDirectStaysAvailable() {
        val builtIn = listOf(
            UpdateMirror("direct", "github.com", "", MirrorKind.PREFIX, TIER_DIRECT),
            UpdateMirror("proxy", "proxy", "https://old.example/", MirrorKind.PREFIX, TIER_FAST),
        )
        val remote = listOf(
            UpdateMirror("proxy", "proxy", "https://new.example/", MirrorKind.PREFIX, TIER_SLOW),
            UpdateMirror("direct", "github.com", "", MirrorKind.PREFIX, TIER_FAST, enabled = false),
            UpdateMirror("extra", "extra", "https://extra.example/", MirrorKind.PREFIX, TIER_FAST),
        )
        val merged = UpdateMirrors.merge(builtIn, remote)
        assertEquals(listOf("extra", "direct", "proxy"), merged.map { it.id })
        assertEquals("https://new.example/", merged.first { it.id == "proxy" }.prefix)
        assertEquals(TIER_DIRECT, merged.first { it.id == "direct" }.tier)
    }

    @Test
    fun pinnedRouteComesFirst() {
        val routes = listOf(
            UpdateMirror("direct", "github.com", "", MirrorKind.PREFIX, TIER_DIRECT),
            UpdateMirror("a", "a", "https://a.example/", MirrorKind.PREFIX, TIER_FAST),
            UpdateMirror("b", "b", "https://b.example/", MirrorKind.PREFIX, TIER_FAST),
        )
        assertEquals(
            listOf("b", "direct", "a"),
            UpdateMirrors.candidates(routes, manifestUrl, "b").map { it.id },
        )
        assertEquals(
            listOf("direct", "a", "b"),
            UpdateMirrors.candidates(routes, manifestUrl, UpdateMirrors.AUTO).map { it.id },
        )
    }

    @Test
    fun probeOrderPutsFastestFirstAndUnreachableLast() = runBlocking {
        val routes = listOf(
            UpdateMirror("slow", "slow", "https://slow.example/", MirrorKind.PREFIX, TIER_FAST),
            UpdateMirror("fast", "fast", "https://fast.example/", MirrorKind.PREFIX, TIER_SLOW),
            UpdateMirror("dead", "dead", "https://dead.example/", MirrorKind.PREFIX, TIER_FAST),
        )
        val probe = MirrorProbe { url ->
            when {
                url.contains("slow") -> 400L
                url.contains("fast") -> 80L
                else -> Long.MAX_VALUE
            }
        }
        assertEquals(
            listOf("fast", "slow", "dead"),
            MirrorOrdering.probeOrder(routes, manifestUrl, probe).map { it.id },
        )
    }
}
