package com.moneylens.app.buddy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BuddyAnimationCatalogTest {

    private fun loadWorkspaceManifest(): String {
        val candidates = listOf(
            File("app/src/main/assets/buddy/manifest.json"),
            File("src/main/assets/buddy/manifest.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate buddy/manifest.json from ${File(".").absolutePath}")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun loadsAllClipsFramesFxAndRoutesFromManifest() {
        val catalog = BuddyAnimationCatalog.parse(loadWorkspaceManifest())

        assertEquals(1, catalog.schemaVersion)
        assertEquals(512, catalog.canvasWidth)
        assertEquals(512, catalog.canvasHeight)
        assertEquals(256, catalog.anchorX)
        assertEquals(470, catalog.anchorY)
        assertEquals(243, catalog.frames.size)
        assertEquals(60, catalog.clips.size)
        assertEquals(5, catalog.fx.size)
        assertEquals(60, catalog.fx.values.sumOf { it.frames.size })
        assertEquals(51, catalog.routeJoins.size)
        assertNotNull(catalog.frames[catalog.masterFrameId])
    }

    @Test
    fun resolvesAliasesAndMissingAssetFallbackToMaster() {
        val catalog = BuddyAnimationCatalog.parse(loadWorkspaceManifest())

        assertEquals("jump_happy", catalog.aliases["success"])
        assertEquals(catalog.resolveClip("jump_happy")?.frames, catalog.resolveClip("success")?.frames)
        assertEquals("jump_happy", catalog.resolveClipId("celebrate"))
        assertEquals("idle", catalog.resolveClipId("drag"))
        assertEquals("curious_left", catalog.resolveClipId("follow_left"))
        assertEquals("curious_right", catalog.resolveClipId("follow_right"))
        assertEquals("idle", catalog.resolveClipId("non_existent_clip"))

        // Missing frame ID falls back to master frame path
        assertEquals(
            catalog.resolveMasterFramePath(),
            catalog.resolveFramePath("missing_frame_id_xyz")
        )
    }

    @Test
    fun rejectsPathTraversalAndUnsafeAssetPaths() {
        assertFalse(BuddyAnimationCatalog.isSafeRelativeAssetPath("../secret.png"))
        assertFalse(BuddyAnimationCatalog.isSafeRelativeAssetPath("frames/../../secret.png"))
        assertFalse(BuddyAnimationCatalog.isSafeRelativeAssetPath("/abs/path/frames/a.png"))
        assertFalse(BuddyAnimationCatalog.isSafeRelativeAssetPath("frames\\a.png"))
        assertFalse(BuddyAnimationCatalog.isSafeRelativeAssetPath("C:frames/a.png"))
        assertFalse(BuddyAnimationCatalog.isSafeRelativeAssetPath("other/a.png"))

        assertTrue(BuddyAnimationCatalog.isSafeRelativeAssetPath("frames/abc.png"))
        assertTrue(BuddyAnimationCatalog.isSafeRelativeAssetPath("fx/sparkle/00.png"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseFailsWhenFramePathContainsTraversal() {
        val poisoned = loadWorkspaceManifest().replace(
            "frames/ddc483e1c99f8a33314405f3.png",
            "frames/../evil.png"
        )
        BuddyAnimationCatalog.parse(poisoned)
    }
}
