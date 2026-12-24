package com.moneylens.app

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore.Images.Media
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.ui.screens.camera.CameraScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VisionPhotosTabQaTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext
    private val resolver = context.contentResolver
    private val evidence = File(context.filesDir, "vision-m4-photos").apply { mkdirs() }
    private val owned = mutableListOf<Uri>()
    private val drafts = mutableListOf<File>()
    private val mediaRows = JSONArray()
    private val results = JSONArray()
    private var activePickerPackage: String? = null

    private fun isSystemPickerPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank() || pkg == context.packageName) return false
        return pkg == "com.google.android.photopicker" ||
            pkg == "com.google.android.providers.media.module" ||
            pkg.contains("photopicker", ignoreCase = true) ||
            pkg.contains("providers.media", ignoreCase = true) ||
            pkg.contains("documentsui", ignoreCase = true)
    }

    @Test fun photosTabDiscoversAndImportsExactFixtures() {
        val bytes = test.context.assets.open("vision-02/QA01.jpg").use { it.readBytes() }
        assertEquals(28213, bytes.size)
        assertEquals("412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378", sha(bytes))
        val arguments = InstrumentationRegistry.getArguments()
        val discovery = arguments.getString("visionPhotosSelect") != "true"
        val measure = arguments.getString("visionPhotosMeasure") == "true"
        check(!measure || !discovery)
        val review = mutableStateOf<Pair<String, String>?>(null)
        val pickerLaunchedAt = java.util.concurrent.atomic.AtomicLong()
        val reviewCallbackAt = java.util.concurrent.atomic.AtomicLong()
        if (measure) {
            val token = File(context.filesDir, "vision-photos-wire.jwt").readText().trim()
            ui.runOnUiThread { AuthSessionStore.save(token, "1", "Photos QA", "", 300) }
        }
        val returned = AtomicReference<Uri?>()
        val callbacks = AtomicInteger()
        val imported = AtomicReference<File?>()
        val request = AtomicReference<Pair<Int, Boolean>?>()
        try {
            publish("QA01", bytes)
            lateinit var owner: ActivityResultRegistryOwner
            ui.activityRule.scenario.onActivity { activity ->
                lateinit var forwarding: ActivityResultRegistry
                val launcher = activity.activityResultRegistry.register("vision-photos-observer",
                    ActivityResultContracts.StartActivityForResult()) { result ->
                    val (code, isPicker) = checkNotNull(request.getAndSet(null))
                    if (isPicker) {
                        returned.set(ActivityResultContracts.PickVisualMedia().parseResult(result.resultCode, result.data))
                        callbacks.incrementAndGet()
                        android.util.Log.i("VisionM4Photos", "Picker callback code=${result.resultCode} authority=${returned.get()?.authority}")
                    }
                    forwarding.dispatchResult(code, result.resultCode, result.data)
                }
                forwarding = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                                                 input: I, options: ActivityOptionsCompat?) {
                        val isPicker = contract is ActivityResultContracts.PickVisualMedia
                        if (isPicker) pickerLaunchedAt.set(SystemClock.elapsedRealtime())
                        check(request.compareAndSet(null, requestCode to isPicker))
                        launcher.launch(contract.createIntent(activity, input), options)
                    }
                }
                owner = object : ActivityResultRegistryOwner {
                    override val activityResultRegistry: ActivityResultRegistry = forwarding
                }
            }
            ui.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    MoneyLensTheme {
                        val active = review.value
                        if (measure && active != null) {
                            ReceiptReviewScreen(active.first, scanType = SmartSnapScanType.PRODUCT,
                                draftUuid = active.second, onBack = { review.value = null },
                                onRetake = { review.value = null })
                        } else {
                            CameraScreen(initialScanType = SmartSnapScanType.PRODUCT,
                                onReviewSmartSnap = { path, type, draftId ->
                                    check(type == SmartSnapScanType.PRODUCT)
                                    reviewCallbackAt.set(SystemClock.elapsedRealtime())
                                    File(path).let { drafts.add(it); imported.set(it) }
                                    if (measure) review.value = path to draftId
                                    android.util.Log.i("VisionM4Photos", "Camera review callback delivered private path")
                                })
                        }
                    }
                }
            }
            fun choose(id: String, fixture: ByteArray, select: Boolean) {
                val before = callbacks.get()
                val prior = imported.get()
                val started = SystemClock.elapsedRealtime()
                openPhotos()
                val tile = discoverTile(id, fixture)
                if (!select) {
                    back()
                    ui.waitUntil(12000) { callbacks.get() == before + 1 }
                    assertNull(returned.get())
                    return
                }
                click(tile)
                val candidateTapped = SystemClock.elapsedRealtime()
                val deadline = SystemClock.uptimeMillis() + 8000
                var confirmed = false
                while (callbacks.get() == before && SystemClock.uptimeMillis() < deadline) {
                    val root = test.uiAutomation.rootInActiveWindow
                    val pkg = root?.packageName?.toString()
                    if (isSystemPickerPackage(pkg)) {
                        activePickerPackage = pkg
                        val visible = nodes(root)
                        val confirmation = visible.firstOrNull {
                            (it.text?.toString() ?: it.contentDescription?.toString()) in
                                setOf("Done", "Add (1)", "Add 1 photo", "Xong", "Thêm (1)", "Thêm 1 ảnh", "Thêm")
                        }
                        if (confirmation != null && !confirmed) {
                            // Only one tile has been clicked in this picker instance and it matched the QA fixture.
                            click(confirmation)
                            confirmed = true
                            android.util.Log.i("VisionM4Photos", "$id explicit single-photo confirmation")
                        }
                        val publicLabels = setOf(
                            "Photos", "Collections", "Albums", "Album", "Ảnh", "Bộ sưu tập",
                            "Add", "Add (1)", "Add 1 photo", "Done", "Xong", "Thêm (1)", "Thêm 1 ảnh", "Thêm",
                            "Select", "Preview", "Cancel", "Back", "Allow", "Use photo", "Hủy", "Huỷ"
                        )
                        File(evidence, "$id-after-click-hierarchy.txt").writeText(visible.joinToString("\n") { node ->
                            val label = listOf(node.text?.toString(), node.contentDescription?.toString())
                                .firstOrNull { it in publicLabels } ?: "[redacted]"
                            val bounds = Rect().also(node::getBoundsInScreen)
                            "${node.className} ${node.viewIdResourceName} $label ${bounds.toShortString()} " +
                                "selected=${node.isSelected} clickable=${node.isClickable}"
                        })
                    }
                    SystemClock.sleep(100)
                }
                results.put(JSONObject().put("fixture", id).put("verifiedTileClicked", true)
                    .put("explicitConfirmation", confirmed).put("pickerCallback", callbacks.get() == before + 1)
                    .put("uriAuthority", returned.get()?.authority ?: JSONObject.NULL))
                check(callbacks.get() == before + 1) { "$id tile clicked but picker callback not delivered" }
                ui.waitUntil(12000) { imported.get() != prior }
                val uri = checkNotNull(returned.get()) { "Picker did not return an image grant" }
                assertEquals("content", uri.scheme)
                assertArrayEquals(fixture, checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
                val file = checkNotNull(imported.get())
                assertTrue(file.canonicalPath.startsWith(context.filesDir.canonicalPath + File.separator))
                val saved = file.readBytes()
                assertArrayEquals(fixture, saved)
                assertEquals(sha(fixture), sha(saved))
                results.put(JSONObject().put("fixture", id).put("pickerUriScheme", uri.scheme)
                    .put("pickerUriAuthority", uri.authority).put("uriIdentifierRedacted", true)
                    .put("appGalleryActionToCallbackMs", reviewCallbackAt.get() - started)
                    .put("pickerLaunchToCallbackMs", reviewCallbackAt.get() - pickerLaunchedAt.get())
                    .put("tileTapToCallbackMs", reviewCallbackAt.get() - candidateTapped)
                    .put("systemPickerClicks", if (confirmed) 2 else 1).put("appGalleryClicks", 1)
                    .put("sourceSha256", sha(fixture)).put("importedSha256", sha(saved)).put("bytes", saved.size))
            }
            choose("QA01", bytes, !discovery)
            if (discovery) return
            if (measure) {
                measureConfirmation()
                ui.onNodeWithText("Chọn ảnh khác").performScrollTo().performClick()
            }
            val second = secondFixture()
            publish("QA02", second)
            choose("QA02", second, true)
            val selected = checkNotNull(imported.get())
            if (measure) {
                ui.waitUntil(12000) {
                    runCatching { ui.onNodeWithContentDescription("Ảnh vật phẩm").fetchSemanticsNode() }.isSuccess
                }
                android.util.Log.i("VisionM4Photos", "QA02 rendered by ReceiptReviewScreen")
                ui.onNodeWithText("Chọn ảnh khác").performScrollTo().performClick()
            }
            val beforeCancel = callbacks.get()
            openPhotos()
            back()
            ui.waitUntil(12000) { callbacks.get() == beforeCancel + 1 }
            assertNull(returned.get())
            assertEquals(selected, imported.get())
            assertArrayEquals(second, selected.readBytes())
            results.put(JSONObject().put("cancelPreservedSha256", sha(selected.readBytes())))
        } finally {
            if (isSystemPickerPackage(test.uiAutomation.rootInActiveWindow?.packageName?.toString())) back()
            if (measure) ui.runOnUiThread { AuthSessionStore.clear() }
            drafts.forEach { it.delete() }
            owned.forEach { resolver.delete(it, null, null) }
            File(evidence, "mediastore-verification.json").writeText(mediaRows.toString(2))
            File(evidence, "picker-results.json").writeText(results.toString(2))
        }
    }

    private fun measureConfirmation() {
        ui.waitUntil(15000) {
            runCatching { ui.onNodeWithTag("vision-qa-replay").assertIsEnabled() }.isSuccess
        }
        ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
        ui.waitUntil(12000) {
            runCatching { ui.onNodeWithText("Trà sen ít đường").fetchSemanticsNode() }.isSuccess
        }
        ui.onNodeWithTag("vision-qa-title").performScrollTo().performTextReplacement("Trà sen Photos QA")
        ui.onNodeWithText("Đồ uống").performScrollTo().performClick()
        ui.onNodeWithText("Thực phẩm").performClick()
        ui.onNodeWithTag("vision-qa-amount").performScrollTo().performTextInput("25000")
        ui.onNodeWithTag("vision-qa-save").performScrollTo().performClick()
        ui.waitUntil(12000) {
            runCatching { ui.onNodeWithText("Đã lưu giao dịch trong kho QA.").fetchSemanticsNode() }.isSuccess
        }
        val input = results.getJSONObject(results.length() - 1)
        results.put(JSONObject().put("measurement", "QA01 gallery-to-confirmation")
            .put("appSemanticClicks", input.getInt("appGalleryClicks") + 4)
            .put("pickerInteractions", input.getInt("systemPickerClicks")).put("textActions", 2)
            .put("composeScrollActions", 5).put("pickerScrollActions", 0)
            .put("pickerLaunchToCallbackMs", input.getLong("pickerLaunchToCallbackMs")).put("confirmedQa", true))
    }

    private fun publish(id: String, bytes: ByteArray) {
        val name = "Vision02-Isolated-$id.jpg"
        val directory = "Pictures/Vision02-Isolated/"
        val taken = System.currentTimeMillis()
        val uri = checkNotNull(resolver.insert(Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(Media.DISPLAY_NAME, name)
            put(Media.RELATIVE_PATH, directory)
            put(Media.MIME_TYPE, "image/jpeg")
            put(Media.DATE_TAKEN, taken)
            put(Media.IS_PENDING, 1)
        }))
        owned.add(uri)
        checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        assertEquals(1, resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null))
        val columns = arrayOf(Media.DISPLAY_NAME, Media.RELATIVE_PATH, "bucket_display_name",
            Media.IS_PENDING, Media.MIME_TYPE, Media.SIZE, Media.DATE_ADDED, Media.DATE_MODIFIED, Media.DATE_TAKEN)
        val record = JSONObject().put("fixture", id)
        checkNotNull(resolver.query(uri, columns, null, null, null)).use {
            check(it.moveToFirst())
            assertEquals(name, it.getString(0))
            assertEquals(directory, it.getString(1))
            assertEquals("Vision02-Isolated", it.getString(2))
            assertEquals(0, it.getInt(3))
            assertEquals("image/jpeg", it.getString(4))
            assertEquals(bytes.size.toLong(), it.getLong(5))
            columns.indices.forEach { i -> record.put(columns[i], it.getString(i) ?: JSONObject.NULL) }
        }
        runCatching { resolver.query(uri, arrayOf("owner_package_name"), null, null, null)?.use {
            if (it.moveToFirst()) record.put("owner_package_name", it.getString(0) ?: "not exposed")
        } }
        val row = ContentUris.parseId(uri)
        checkNotNull(resolver.query(Media.EXTERNAL_CONTENT_URI, arrayOf("_id"),
            "_id=? AND is_pending=0", arrayOf(row.toString()), null)).use {
            check(it.moveToFirst() && it.getLong(0) == row)
        }
        val stored = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        assertArrayEquals(bytes, stored)
        record.put("sha256", sha(stored)).put("externalCollectionMember", true)
        mediaRows.put(record)
        android.util.Log.i("VisionM4Photos", "MediaStore verified: $record")
    }

    private fun openPhotos() {
        val tags = listOf("camera-photo-picker", "camera-pick-photo-fallback")
        fun enabled() = tags.firstOrNull { tag -> runCatching { ui.onNodeWithTag(tag).assertIsEnabled() }.isSuccess }
        ui.waitUntil(18000) { enabled() != null }
        ui.onNodeWithTag(checkNotNull(enabled())).performClick()
        val photoTabLabels = setOf("Photos", "Ảnh")
        val collectionTabLabels = setOf("Collections", "Albums", "Album", "Bộ sưu tập")
        val deadline = SystemClock.uptimeMillis() + 12000
        while (SystemClock.uptimeMillis() < deadline) {
            val root = test.uiAutomation.rootInActiveWindow
            val pkg = root?.packageName?.toString()
            if (isSystemPickerPackage(pkg)) {
                activePickerPackage = pkg
                val visible = nodes(root)
                val tab = visible.firstOrNull {
                    it.text?.toString() in photoTabLabels || it.contentDescription?.toString() in photoTabLabels
                }
                val competingTab = visible.firstOrNull {
                    it.text?.toString() in collectionTabLabels || it.contentDescription?.toString() in collectionTabLabels
                }
                val photosGrid = visible.any {
                    val desc = it.contentDescription?.toString().orEmpty()
                    val id = it.viewIdResourceName.orEmpty()
                    desc.startsWith("Photo taken", true) ||
                        desc.startsWith("Ảnh được chụp", true) ||
                        desc.startsWith("Ảnh chụp", true) ||
                        id.endsWith("icon_thumbnail") ||
                        id.endsWith("picker_tab_recyclerview")
                }
                if (tab != null) {
                    val selected = tab.isSelected || tab.parent?.isSelected == true
                    val clicked = if (selected) false else tab.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (selected || clicked || (photosGrid && competingTab?.isSelected != true)) {
                        android.util.Log.i("VisionM4Photos",
                            "Photos active, selected=$selected clicked=$clicked photoGrid=$photosGrid owner=$pkg")
                        return
                    }
                } else if (pkg?.contains("documentsui", true) == true || photosGrid) {
                    android.util.Log.i("VisionM4Photos", "Fallback picker/grid active, owner=$pkg")
                    return
                }
            }
            SystemClock.sleep(100)
        }
        error("System Photo Picker Photos tab was not exposed")
    }

    private fun nodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
        buildList {
            fun visit(node: AccessibilityNodeInfo, depth: Int) {
                if (depth > 18 || size > 300) return
                add(node)
                for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
        }

    private fun discoverTile(id: String, bytes: ByteArray): AccessibilityNodeInfo {
        val source = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        val deadline = SystemClock.uptimeMillis() + 12000
        try {
            while (SystemClock.uptimeMillis() < deadline) {
                val root = test.uiAutomation.rootInActiveWindow
                val pkg = root?.packageName?.toString()
                if (isSystemPickerPackage(pkg)) {
                    activePickerPackage = pkg
                    val visible = nodes(root)
                    val hierarchy = visible.joinToString("\n") { node ->
                        val bounds = Rect().also(node::getBoundsInScreen)
                        val desc = node.contentDescription?.toString().orEmpty()
                        val label = listOf(node.text?.toString(), node.contentDescription?.toString())
                            .firstOrNull { it in setOf("Photos", "Collections", "Albums", "Album", "Ảnh", "Bộ sưu tập") }
                            ?: if (desc.startsWith("Photo taken", true) || desc.startsWith("Ảnh được chụp", true)) "photo" else "[redacted]"
                        "${node.className} ${node.viewIdResourceName} $label ${bounds.toShortString()} clickable=${node.isClickable} selected=${node.isSelected} scroll=${node.isScrollable}"
                    }
                    File(evidence, "$id-hierarchy.txt").writeText(hierarchy)
                    val screen = test.uiAutomation.takeScreenshot()
                    if (screen != null) try {
                        val candidates = visible.mapNotNull { node ->
                            if (!node.isClickable || node.packageName?.toString() != pkg) return@mapNotNull null
                            val bounds = Rect().also(node::getBoundsInScreen)
                            if (bounds.width() < 80 || bounds.height() < 80 ||
                                abs(bounds.width() - bounds.height()) > bounds.width() / 12 ||
                                bounds.left < 0 || bounds.top < 0 || bounds.right > screen.width ||
                                bounds.bottom > screen.height) return@mapNotNull null
                            Triple(node, bounds, distance(screen, bounds, source))
                        }.distinctBy { it.second }.sortedBy { it.third }
                        val best = candidates.firstOrNull()
                        val candidateScores = candidates.take(5).map { it.third }
                        File(evidence, "$id-match.json").writeText(JSONObject().put("fixture", id)
                            .put("pickerPackage", pkg).put("candidateCount", candidates.size)
                            .put("scores", JSONArray(candidateScores)).put("scrollOperations", 0).toString(2))
                        if (best != null && best.third < 12.0 &&
                            (candidates.getOrNull(1)?.third ?: 255.0) - best.third > 14.0) {
                            // Copy only the independently matched square; never export the rest of the screen.
                            val matched = Bitmap.createBitmap(screen, best.second.left, best.second.top,
                                best.second.width(), best.second.height())
                            try {
                                File(evidence, "$id-matched-only.png").outputStream().use {
                                    assertTrue(matched.compress(Bitmap.CompressFormat.PNG, 100, it))
                                }
                            } finally { matched.recycle() }
                            android.util.Log.i("VisionM4Photos", "$id verified candidate, scores=$candidateScores")
                            return best.first
                        }
                    } finally { screen.recycle() }
                }
                SystemClock.sleep(150)
            }
            error("No unique, visually matched $id tile in visible Photos grid; nothing selected")
        } finally { source.recycle() }
    }

    private fun distance(screen: Bitmap, bounds: Rect, source: Bitmap): Double {
        val side = minOf(source.width, source.height)
        val xOffset = (source.width - side) / 2
        val yOffset = (source.height - side) / 2
        var total = 0
        for (y in 1..9) for (x in 1..9) {
            val expected = source.getPixel(xOffset + side * x / 10, yOffset + side * y / 10)
            val actual = screen.getPixel(bounds.left + bounds.width() * x / 10, bounds.top + bounds.height() * y / 10)
            total += abs(Color.red(expected) - Color.red(actual)) +
                abs(Color.green(expected) - Color.green(actual)) + abs(Color.blue(expected) - Color.blue(actual))
        }
        return total / 243.0
    }

    private fun click(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        check(target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }

    private fun back() {
        test.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun secondFixture(): ByteArray {
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawColor(Color.rgb(9, 49, 130))
            paint.color = Color.rgb(0, 238, 184)
            canvas.drawRect(26f, 25f, 455f, 161f, paint)
            paint.color = Color.rgb(253, 20, 136)
            canvas.drawRect(95f, 338f, 490f, 488f, paint)
            paint.color = Color.WHITE
            paint.textSize = 86f
            canvas.drawText("QA02", 110f, 280f, paint)
            return ByteArrayOutputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 96, it))
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
