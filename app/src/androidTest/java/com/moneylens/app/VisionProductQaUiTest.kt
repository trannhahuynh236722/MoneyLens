package com.moneylens.app

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.Lifecycle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.ui.screens.camera.QaExpenseCategory
import com.moneylens.app.ui.screens.camera.QaVisionAccount
import com.moneylens.app.ui.screens.camera.QaSavedExpense
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import com.moneylens.app.ui.screens.camera.CameraScreen
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.ui.screens.camera.QaVisionOutcome
import com.moneylens.app.ui.screens.camera.QaVisionRepository
import com.moneylens.app.ui.screens.camera.QaVisionResult
import com.moneylens.app.ui.screens.camera.VisionProductQaScreen
import com.moneylens.app.ui.screens.camera.qaExpenseReview
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VisionProductQaUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val fakeAccount = QaVisionAccount(
        "USD", "America/Los_Angeles", "2026-12-14",
        listOf(QaExpenseCategory(310,"Đồ uống","EXPENSE","USER",true,false)),
        mapOf("qa-drinks" to 310L)
    )

    @Test fun replayThroughLocalBackendThenEditAndConfirmOnce() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("visionWire") == "true")
        val image = fixture()
        val saves = mutableListOf<QaSavedExpense>()
        val gate = CompletableDeferred<Unit>()
        val token = requireNotNull(InstrumentationRegistry.getArguments().getString("visionJwt"))
        ui.runOnUiThread {
            AuthSessionStore.save(token, "1", "Vision QA", "", 300)
        }
        try {
            ui.setContent {
                MoneyLensTheme {
                    VisionProductQaScreen(image.path, {}, {}, { fixture ->
                        gate.await()
                        QaVisionRepository.recognize(fixture)
                    }, confirmQa = { id, review ->
                        QaVisionRepository.confirm(id, review)?.also { saves.add(it) }
                    })
                }
            }
            ui.waitUntil(5000) { runCatching { ui.onNodeWithTag("vision-qa-replay").assertIsEnabled() }.isSuccess }
            ui.onNodeWithText("Sẵn sàng nhận diện").assertExists()
            awaitIme(false)
            capture("01-selected-image")
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.onNodeWithTag("vision-qa-loading").assertExists()
            capture("02-loading")
            gate.complete(Unit)
            ui.waitUntil(10000) { runCatching { ui.onNodeWithText("Trà sen ít đường").fetchSemanticsNode() }.isSuccess }
            ui.onNodeWithText("Đồ uống").assertExists()
            ui.onNodeWithText("Ngày ghi nhận: " + LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))).assertExists()
            ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
            capture("03-recognition-review")
            ui.onNodeWithTag("vision-qa-title").performScrollTo().performTextReplacement("Trà sen QA")
            ui.onNodeWithText("Đồ uống").performScrollTo().performClick()
            ui.onNodeWithText("Thực phẩm").performClick()
            val amountField = ui.onNodeWithTag("vision-qa-amount")
            amountField.performScrollTo().performClick()
            awaitIme(true)
            amountField.performTextInput("25000")
            ui.onNodeWithText("25.000", substring = true).assertExists()
            awaitIme(true)
            capture("04-amount-entry")
            amountField.performImeAction()
            awaitIme(false)
            amountField.assertIsNotFocused()
            ui.onNodeWithText("25000").assertExists()
            ui.onNodeWithTag("vision-qa-save").performScrollTo().performClick()
            ui.waitUntil(10000) { runCatching { ui.onNodeWithText("Đã lưu giao dịch trong kho QA.").fetchSemanticsNode() }.isSuccess }
            ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
            capture("06-confirmation-success")
            ui.runOnIdle {
                assertEquals(1,saves.size)
                assertEquals(true,saves.single().qaOnly)
            }
        } finally {
            ui.runOnUiThread { AuthSessionStore.clear() }
        }
    }

    @Test fun approvedMouseReplayOverQaWire() =
        assertApprovedReplay("RW-ELEC-01", "Chuột máy tính", "Thiết bị điện tử")

    @Test fun approvedSettingSprayReplayOverQaWire() =
        assertApprovedReplay("RW-PER-03", "Xịt khóa nền", "Chăm sóc cá nhân")

    private fun assertApprovedReplay(id: String, title: String, category: String) {
        val test = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("visionWire") == "true")
        val token = requireNotNull(InstrumentationRegistry.getArguments().getString("visionJwt"))
        val image = File(test.targetContext.cacheDir, "$id.jpg")
        test.context.assets.open("vision-04a/$id.jpg").use { input ->
            image.outputStream().use(input::copyTo)
        }
        ui.runOnUiThread { AuthSessionStore.save(token, "1", "Vision QA", "", 300) }
        try {
            ui.setContent { MoneyLensTheme { VisionProductQaScreen(image.path, {}, {}, QaVisionRepository::recognize) } }
            awaitReplay()
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.waitUntil(10000) { runCatching { ui.onNodeWithText(title).fetchSemanticsNode() }.isSuccess }
            ui.onNodeWithText(category).assertExists()
            ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
            capture("vision-04a-$id")
        } finally {
            ui.runOnUiThread { AuthSessionStore.clear() }
            image.delete()
        }
    }

    @Test fun cancellationAndManualFallbackKeepTheImage() {
        val image = fixture()
        ui.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, {
                    delay(100000)
                    QaVisionOutcome.ProviderError
                }, loadAccount = { fakeAccount }, createManualDraft = { "fixture-draft" })
            }
        }
        ui.waitUntil(5000) { runCatching { ui.onNodeWithTag("vision-qa-replay").assertIsEnabled() }.isSuccess }
        ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
        ui.onNodeWithText("Hủy").performScrollTo().performClick()
        ui.onNodeWithText("Đã hủy nhận diện").assertExists()
        ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
        ui.onNodeWithTag("vision-qa-title").assertExists()
        ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
        capture("05-manual-fallback")
    }

    @Test fun unknownAndValidation() {
        val image = productTextFixture("hybrid-unknown-blank.png", blank = true)
        ui.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, {
                    QaVisionOutcome.Available(QaVisionResult(null,null,null,null,null,"SYNTHETIC_FAKE",true,null,null,null,null))
                }, loadAccount = { fakeAccount }, createManualDraft = { "fixture-draft" })
            }
        }
        chooseHybridScenario("Không nhận diện được")
        val message = "Bạn có thể chọn ảnh khác hoặc nhập thông tin nhé!"
        ui.waitUntil(15000) { runCatching { ui.onNodeWithText(message).assertExists() }.isSuccess }
        ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
        capture("hybrid-unknown-manual")
        assertNull(qaExpenseReview("QA",310,"0",fakeAccount))
        assertNull(qaExpenseReview("QA",null,"500",fakeAccount))
        assertNull(qaExpenseReview("QA",999,"500",fakeAccount))
        assertEquals("USD",qaExpenseReview("QA",310,"12,50",fakeAccount)?.currency)
    }

    @Test fun recreationWhileLoadingCancelsWithoutStartingSecondRequest() {
        val image = fixture()
        val starts = java.util.concurrent.atomic.AtomicInteger()
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, {
                    starts.incrementAndGet()
                    delay(100000)
                    QaVisionOutcome.ProviderError
                }, loadAccount = { fakeAccount })
            }
        }
        awaitReplay()
        ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
        ui.waitUntil(5000) { starts.get() == 1 }
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Đã hủy nhận diện").assertExists()
        assertEquals(1,starts.get())
    }

    @Test fun reviewRetainsEditsAndCurrencyThroughRecreation() {
        val image = fixture()
        val starts = java.util.concurrent.atomic.AtomicInteger()
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, {
                    starts.incrementAndGet()
                    QaVisionOutcome.Available(QaVisionResult("Nhãn QA","Đồ uống","qa-drinks",null,null,
                        "SYNTHETIC_FAKE",true,null,null,null,null,"qa-test-draft"))
                }, loadAccount = { fakeAccount })
            }
        }
        awaitReplay()
        ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
        ui.onNodeWithTag("vision-qa-title").performScrollTo().performTextReplacement("Đã sửa QA")
        ui.onNodeWithTag("vision-qa-amount").performScrollTo().performTextInput("12.50")
        ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        ui.onNodeWithText("Đã sửa QA").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Đã sửa QA").assertExists()
        ui.onNodeWithText("Số tiền (USD)").assertExists()
        ui.onNodeWithTag("vision-qa-save").assertIsEnabled()
        assertEquals(1,starts.get())
    }

    @Test fun httpErrorOverWirePermitsManualReviewWithoutRetake() {
        val token = InstrumentationRegistry.getArguments().getString("visionJwt")
        assumeTrue(token != null)
        val image = fixture()
        ui.runOnUiThread { AuthSessionStore.save(requireNotNull(token),"1","Vision QA","",300) }
        try {
            ui.setContent {
                MoneyLensTheme {
                    VisionProductQaScreen(image.path, {}, {}, {
                        QaVisionRepository.recognize("invalid-fixture-from-qa")
                    }, localEvidence = { null })
                }
            }
            awaitReplay()
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.waitUntil(10000) { runCatching { ui.onNodeWithText("Bạn vẫn có thể nhập thông tin chi tiêu nhé!").fetchSemanticsNode() }.isSuccess }
            ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
            ui.onNodeWithTag("vision-qa-title").assertExists()
        } finally { ui.runOnUiThread { AuthSessionStore.clear() } }
    }

    @Test fun invalidImageCantReplayThroughProductReviewEntry() {
        assumeTrue(BuildConfig.VISION_PRODUCT_QA)
        val test = InstrumentationRegistry.getInstrumentation()
        val file = File(test.targetContext.cacheDir,"vision02-invalid-image.jpg").apply { writeText("not a JPEG") }
        ui.setContent {
            MoneyLensTheme {
                ReceiptReviewScreen(file.path, scanType = SmartSnapScanType.PRODUCT, onBack = {}, onRetake = {}, diagnosticQa = true)
            }
        }
        ui.onNodeWithTag("vision-qa-replay").assertIsNotEnabled()
        ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
        ui.onNodeWithTag("vision-qa-title").assertExists()
    }

    @Test fun existingCameraEntryOpensSystemPickerAndCancelsWithoutDraft() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val imported = java.util.concurrent.atomic.AtomicInteger()
        ui.setContent {
            MoneyLensTheme {
                CameraScreen(initialScanType = SmartSnapScanType.PRODUCT,
                    onReviewSmartSnap = { _, _, _ -> imported.incrementAndGet() })
            }
        }
        val pickerTags = listOf("camera-photo-picker", "camera-pick-photo-fallback")
        ui.waitUntil(18000) {
            pickerTags.any { runCatching { ui.onNodeWithTag(it).assertIsEnabled() }.isSuccess }
        }
        val expectedTag = InstrumentationRegistry.getArguments().getString("visionPickerEntryTag")
        val pickerTag = expectedTag ?: pickerTags.first {
            runCatching { ui.onNodeWithTag(it).assertIsEnabled() }.isSuccess
        }
        ui.onNodeWithTag(pickerTag).assertIsEnabled().performClick()
        fun foregroundActivity(): String =
            instrumentation.uiAutomation.executeShellCommand("dumpsys activity activities").let { descriptor ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().useLines { lines ->
                    lines.firstOrNull {
                        it.contains("topResumedActivity") || it.trimStart().startsWith("ResumedActivity:")
                    }.orEmpty()
                }
            }
        ui.waitUntil(30000) {
            val resumed = foregroundActivity()
            resumed.contains("photopicker", ignoreCase = true) ||
                resumed.contains("providers.media", ignoreCase = true) ||
                resumed.contains("documentsui", ignoreCase = true)
        }
        android.util.Log.i("Vision04A1Picker", "System activity opened from " + pickerTag)
        // A resumed activity can precede an interactive window during the picker transition.
        ui.waitUntil(30000) {
            val pkg = instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString().orEmpty()
            pkg.contains("photopicker", ignoreCase = true) ||
                pkg.contains("providers.media", ignoreCase = true) ||
                pkg.contains("documentsui", ignoreCase = true)
        }
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK")
        ).use { it.readBytes() }
        ui.waitUntil(18000) { foregroundActivity().contains(context.packageName + "/") }
        ui.onNodeWithTag(pickerTag).assertIsEnabled()
        android.util.Log.i("Vision04A1Picker", "Back returned to camera without a draft")
        assertEquals(0, imported.get())
    }

    @Test fun connectionLossKeepsImageAndAllowsManualReview() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("visionOffline") == "true")
        val token = requireNotNull(arguments.getString("visionJwt"))
        ui.runOnUiThread { AuthSessionStore.save(token,"1","Vision QA","",300) }
        try {
            val image = fixture()
            ui.setContent {
                MoneyLensTheme { VisionProductQaScreen(image.path, {}, {}, QaVisionRepository::recognize,
                    loadAccount = { fakeAccount }, createManualDraft = { null }) }
            }
            awaitReplay()
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.waitUntil(15000) { runCatching { ui.onNodeWithText("Không kết nối được máy chủ QA").fetchSemanticsNode() }.isSuccess }
            capture("07-wire-offline")
            ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
            ui.onNodeWithTag("vision-qa-title").assertExists()
            ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
        } finally { ui.runOnUiThread { AuthSessionStore.clear() } }
    }

    @Test fun virtualCameraPermissionAndCaptureStayOnDevice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY))
        val path = java.util.concurrent.atomic.AtomicReference<String>()
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ui.setContent {
            MoneyLensTheme {
                val permissionRevision = remember { mutableIntStateOf(0) }
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    permissionRevision.intValue++
                }
                key(permissionRevision.intValue) {
                    CameraScreen(initialScanType = SmartSnapScanType.PRODUCT,
                        onRequestPermission = { launcher.launch(android.Manifest.permission.CAMERA) },
                        onReviewSmartSnap = { file, type, _ -> if (type == SmartSnapScanType.PRODUCT) path.set(file) })
                }
            }
        }
        if (!granted) {
            ui.onNodeWithText("Cấp quyền Camera").performClick()
            var allow: AccessibilityNodeInfo? = null
            ui.waitUntil(12000) {
                fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (node.viewIdResourceName?.endsWith("permission_allow_foreground_only_button") == true) return node
                    for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                    return null
                }
                allow = find(instrumentation.uiAutomation.rootInActiveWindow)
                allow != null
            }
            check(allow?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
        }
        fun findPreview(view: android.view.View): androidx.camera.view.PreviewView? {
            if (view is androidx.camera.view.PreviewView) return view
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) {
                    findPreview(view.getChildAt(index))?.let { return it }
                }
            }
            return null
        }
        ui.waitUntil(30000) {
            ui.runOnIdle {
                val preview = findPreview(ui.activity.window.decorView)
                preview?.previewStreamState?.value == androidx.camera.view.PreviewView.StreamState.STREAMING &&
                    preview.bitmap?.let { frame ->
                        val valid = frame.width > 0 && frame.height > 0
                        frame.recycle()
                        valid
                    } == true
            }
        }
        capture("vision-04a.1-camera-preview")
        ui.waitUntil(25000) { runCatching { ui.onNodeWithContentDescription("Chụp sản phẩm").assertIsEnabled() }.isSuccess }
        ui.onNodeWithContentDescription("Chụp sản phẩm").performClick()
        ui.waitUntil(18000) { runCatching { ui.onNodeWithText("Đã chụp sản phẩm thành công!").fetchSemanticsNode() }.isSuccess }
        ui.onNodeWithText("Đã hiểu").performClick()
        ui.onNodeWithText("Xem lại AI").performClick()
        ui.waitUntil(5000) { path.get()?.let { File(it).length() > 0 } == true }
        val captured = File(checkNotNull(path.get()))
        val bitmap = checkNotNull(android.graphics.BitmapFactory.decodeFile(captured.path))
        try {
            check(bitmap.width > 0 && bitmap.height > 0)
            android.util.Log.i("Vision04A1Camera", "Decoded JPEG " + bitmap.width + "x" + bitmap.height)
            capture("08-camera-capture")
        } finally {
            bitmap.recycle()
            captured.delete()
        }
    }

    @Test fun galleryFixtureContentUriImportsExactBytesIntoPrivateDraft() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Vision02-isolated-QA01.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Vision02-QA")
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        var privateFile: File? = null
        try {
            val bytes = test.context.assets.open("vision-02/QA01.jpg").use { it.readBytes() }
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            val ready = android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, ready, null, null)
            val result = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                com.moneylens.app.data.smartsnap.SmartSnapPrivacyStorage.importContentUriToPrivateDraft(
                    context, uri, "local", com.moneylens.app.data.smartsnap.SnapDraftResult.newUuid()
                )
            }
            check(result is com.moneylens.app.data.smartsnap.PrivateImageImportResult.Success)
            privateFile = result.privateFile
            org.junit.Assert.assertArrayEquals(bytes, privateFile.readBytes())
        } finally {
            privateFile?.delete()
            resolver.delete(uri, null, null)
        }
    }

    @Test fun systemPhotoPickerSelectsIsolatedQaAlbum() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val resolver = context.contentResolver
        val album = "Vision02-Isolated"
        val displayName = "Vision02-Isolated-QA01.jpg"
        val expectedSha = "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378"
        val images = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        fun sha256(data: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(data).joinToString("") { "%02x".format(it) }
        val bytes = test.context.assets.open("vision-02/QA01.jpg").use { it.readBytes() }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$album")
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(images, values))
        val imported = java.util.concurrent.atomic.AtomicReference<File>()
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            assertEquals(1, resolver.update(uri, android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null))
            val columns = arrayOf("_display_name", "relative_path", "bucket_display_name", "is_pending", "mime_type", "_size")
            checkNotNull(resolver.query(uri, columns, null, null, null)).use { cursor ->
                check(cursor.moveToFirst()) { "Published synthetic QA image missing by item URI" }
                assertEquals(displayName, cursor.getString(0))
                assertEquals("Pictures/$album/", cursor.getString(1))
                assertEquals(album, cursor.getString(2))
                assertEquals(0, cursor.getInt(3))
                assertEquals("image/jpeg", cursor.getString(4))
                assertEquals(bytes.size.toLong(), cursor.getLong(5))
                android.util.Log.i("VisionM4Picker", "Published $uri: ${columns.indices.joinToString { cursor.getString(it) }}")
            }
            val rowId = android.content.ContentUris.parseId(uri)
            checkNotNull(resolver.query(images, arrayOf("_id"), "_id=? AND is_pending=0",
                arrayOf(rowId.toString()), null)).use { cursor ->
                check(cursor.moveToFirst() && cursor.getLong(0) == rowId) { "Published QA image missing from external collection" }
            }
            val stored = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
            org.junit.Assert.assertArrayEquals(bytes, stored)
            assertEquals(expectedSha, sha256(stored))
            android.util.Log.i("VisionM4Picker", "External collection row verified, source SHA-256=$expectedSha")
            val permission = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ui.setContent {
                MoneyLensTheme {
                    CameraScreen(initialScanType = SmartSnapScanType.PRODUCT,
                        onReviewSmartSnap = { path, type, _ ->
                            if (type == SmartSnapScanType.PRODUCT) imported.set(File(path))
                        })
                }
            }
            val picker = if (permission) "camera-photo-picker" else "camera-pick-photo-fallback"
            ui.waitUntil(18000) {
                runCatching { ui.onNodeWithTag(picker).assertIsEnabled() }.isSuccess ||
                    runCatching { ui.onNodeWithTag("camera-pick-photo-fallback").assertIsEnabled() }.isSuccess
            }
            try { ui.onNodeWithTag(picker).performClick() }
            catch (_: AssertionError) { ui.onNodeWithTag("camera-pick-photo-fallback").performClick() }

            android.util.Log.i("VisionM4Picker", "picker launch returned")
            fun isPickerPkg(pkg: String?): Boolean {
                if (pkg.isNullOrBlank() || pkg == context.packageName) return false
                return pkg.contains("photopicker", true) || pkg.contains("providers.media", true) ||
                    pkg.contains("documentsui", true)
            }
            fun find(root: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
                if (root == null) return null
                if (matches(root)) return root
                for (i in 0 until root.childCount) find(root.getChild(i), matches)?.let { return it }
                return null
            }

            // A system activity owns the window now. Compose idling tracks only the host.
            fun awaitPickerNode(label: String, albumOnly: Boolean = false, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
                val deadline = android.os.SystemClock.uptimeMillis() + 12_000
                while (android.os.SystemClock.uptimeMillis() < deadline) {
                    val root = test.uiAutomation.rootInActiveWindow
                    if (!albumOnly || find(root) { it.text?.toString() == album } != null) {
                        find(root, matches)?.let { return it }
                    }
                    android.os.SystemClock.sleep(100)
                }
                error("System Photo Picker did not expose $label")
            }
            fun click(node: AccessibilityNodeInfo) {
                var item: AccessibilityNodeInfo? = node
                while (item != null && !item.isClickable) item = item.parent
                check(item?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            }
            fun tryClickLabel(vararg labels: String): Boolean {
                val deadline = android.os.SystemClock.uptimeMillis() + 10_000
                while (android.os.SystemClock.uptimeMillis() < deadline) {
                    val root = test.uiAutomation.rootInActiveWindow
                    val match = find(root) { node ->
                        isPickerPkg(node.packageName?.toString()) &&
                            (node.text?.toString() in labels || node.contentDescription?.toString() in labels)
                    }
                    if (match != null) {
                        click(match)
                        android.util.Log.i("VisionM4Picker", "selected ${match.text ?: match.contentDescription}")
                        return true
                    }
                    android.os.SystemClock.sleep(100)
                }
                return false
            }
            fun scrollForAlbum(timeoutMs: Long): AccessibilityNodeInfo? {
                val albumDeadline = android.os.SystemClock.uptimeMillis() + timeoutMs
                var scrolls = 0
                while (android.os.SystemClock.uptimeMillis() < albumDeadline) {
                    val root = test.uiAutomation.rootInActiveWindow
                    if (isPickerPkg(root?.packageName?.toString())) {
                        val found = find(root) { it.text?.toString() == album || it.contentDescription?.toString() == album }
                        if (found != null) {
                            android.util.Log.i("VisionM4Picker", "Found album=$album after scrolls=$scrolls")
                            return found
                        }
                        val grid = find(root) { it.isScrollable }
                        if (grid?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true) scrolls++
                    }
                    android.os.SystemClock.sleep(250)
                }
                android.util.Log.i("VisionM4Picker", "Album=$album not found after scrolls=$scrolls")
                return null
            }
            fun matchExactFixtureTileOnPhotosTab(sourceBytes: ByteArray): AccessibilityNodeInfo? {
                val source = android.graphics.BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size) ?: return null
                try {
                    val deadline = android.os.SystemClock.uptimeMillis() + 12_000
                    while (android.os.SystemClock.uptimeMillis() < deadline) {
                        val root = test.uiAutomation.rootInActiveWindow
                        val pkg = root?.packageName?.toString()
                        if (isPickerPkg(pkg)) {
                            val visible = buildList {
                                fun visit(n: AccessibilityNodeInfo, d: Int) {
                                    if (d > 18 || size > 300) return
                                    add(n)
                                    for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, d + 1) }
                                }
                                visit(root, 0)
                            }
                            val screen = test.uiAutomation.takeScreenshot()
                            if (screen != null) try {
                                val side = minOf(source.width, source.height)
                                val xOff = (source.width - side) / 2
                                val yOff = (source.height - side) / 2
                                fun dist(b: android.graphics.Rect): Double {
                                    var total = 0
                                    for (y in 1..9) for (x in 1..9) {
                                        val exp = source.getPixel(xOff + side * x / 10, yOff + side * y / 10)
                                        val act = screen.getPixel(b.left + b.width() * x / 10, b.top + b.height() * y / 10)
                                        total += kotlin.math.abs(android.graphics.Color.red(exp) - android.graphics.Color.red(act)) +
                                            kotlin.math.abs(android.graphics.Color.green(exp) - android.graphics.Color.green(act)) +
                                            kotlin.math.abs(android.graphics.Color.blue(exp) - android.graphics.Color.blue(act))
                                    }
                                    return total / 243.0
                                }
                                val candidates = visible.mapNotNull { node ->
                                    if (!node.isClickable || node.packageName?.toString() != pkg) return@mapNotNull null
                                    val b = android.graphics.Rect().also(node::getBoundsInScreen)
                                    if (b.width() < 80 || b.height() < 80 ||
                                        kotlin.math.abs(b.width() - b.height()) > b.width() / 12 ||
                                        b.left < 0 || b.top < 0 || b.right > screen.width || b.bottom > screen.height) return@mapNotNull null
                                    Triple(node, b, dist(b))
                                }.distinctBy { it.second }.sortedBy { it.third }
                                val best = candidates.firstOrNull()
                                if (best != null && best.third < 12.0 &&
                                    (candidates.getOrNull(1)?.third ?: 255.0) - best.third > 14.0) {
                                    return best.first
                                }
                            } finally { screen.recycle() }
                        }
                        android.os.SystemClock.sleep(150)
                    }
                    return null
                } finally { source.recycle() }
            }

            val openedCollections = tryClickLabel("Collections", "Albums", "Album", "Bộ sưu tập")
            var albumNode = if (openedCollections) scrollForAlbum(8_000) else null
            if (albumNode == null && openedCollections) {
                val onDevice = find(test.uiAutomation.rootInActiveWindow) {
                    it.text?.toString() in setOf("On this device", "Trên thiết bị này") ||
                        it.contentDescription?.toString() in setOf("On this device", "Trên thiết bị này")
                }
                if (onDevice != null) {
                    click(onDevice)
                    albumNode = scrollForAlbum(6_000)
                }
            }
            if (albumNode != null) {
                click(albumNode)
                click(awaitPickerNode("isolated QA thumbnail", albumOnly = true) { node ->
                    val id = node.viewIdResourceName.orEmpty()
                    val desc = node.contentDescription?.toString().orEmpty()
                    id.contains("thumbnail", true) || id.endsWith("/image_view") ||
                        desc.startsWith("Photo taken", true) || desc.startsWith("Ảnh được chụp", true)
                })
            } else {
                check(tryClickLabel("Photos", "Ảnh") || isPickerPkg(test.uiAutomation.rootInActiveWindow?.packageName?.toString())) {
                    "System Photo Picker did not expose Collections/Albums/Album or Photos/Ảnh"
                }
                val tile = checkNotNull(matchExactFixtureTileOnPhotosTab(bytes)) {
                    "System Photo Picker did not expose $album or visually matched QA01 tile"
                }
                click(tile)
            }
            val confirmDeadline = android.os.SystemClock.uptimeMillis() + 5_000
            while (imported.get()?.isFile != true && android.os.SystemClock.uptimeMillis() < confirmDeadline) {
                val root = test.uiAutomation.rootInActiveWindow
                if (isPickerPkg(root?.packageName?.toString())) {
                    val confirmBtn = find(root) {
                        (it.text?.toString() ?: it.contentDescription?.toString()) in
                            setOf("Done", "Add (1)", "Add 1 photo", "Xong", "Thêm (1)", "Thêm 1 ảnh", "Thêm")
                    }
                    if (confirmBtn != null) {
                        click(confirmBtn)
                        break
                    }
                }
                android.os.SystemClock.sleep(100)
            }
            ui.waitUntil(12000) { imported.get()?.isFile == true }
            val selected = imported.get().readBytes()
            org.junit.Assert.assertArrayEquals(bytes, selected)
            assertEquals(expectedSha, sha256(selected))
        } catch (failure: Exception) {
            captureSanitizedPickerFailure(test, album)
            throw failure
        } finally {
            imported.get()?.delete()
            resolver.delete(uri, null, null)
            val pkg = test.uiAutomation.rootInActiveWindow?.packageName?.toString()
            if (pkg != null && pkg != context.packageName &&
                (pkg.contains("photopicker", true) || pkg.contains("providers.media", true) || pkg.contains("documentsui", true))) {
                test.uiAutomation.executeShellCommand("input keyevent 4").close()
            }
        }
    }

    private fun captureSanitizedPickerFailure(test: android.app.Instrumentation, album: String) {
        val allowed = setOf("Photos", "Collections", "Albums", "Album", "Ảnh", "Bộ sưu tập", "On this device",
            "Trên thiết bị này", "Camera", "Screenshots", "Downloads", "Favorites", "Videos", "Browse",
            "More options", album)
        val masks = mutableListOf<android.graphics.Rect>()
        val lines = mutableListOf<String>()
        val root = test.uiAutomation.rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val info = runCatching { test.targetContext.packageManager.getPackageInfo(pkg, 0) }.getOrNull()
        lines += "package=$pkg version=${info?.versionName ?: "not visible to app"}"
        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 16 || lines.size >= 220) return
            val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .firstOrNull { it in allowed }
            val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
            lines += "  ".repeat(depth) + "${node.className} ${node.viewIdResourceName} " +
                "${label ?: "[redacted]"} ${bounds.toShortString()} scrollable=${node.isScrollable}"
            // Copy only the pixels inside known, small toolbar text labels.
            if (label in setOf("Photos", "Collections", "Albums", "Album", "Ảnh") &&
                node.childCount == 0 && bounds.height() in 1..240) masks.add(bounds)
            for (i in 0 until node.childCount) visit(node.getChild(i), depth + 1)
        }
        visit(root, 0)
        val folder = File(test.targetContext.filesDir, "vision-m4-picker-diagnostics").apply { mkdirs() }
        File(folder, "picker-redacted-hierarchy.txt").writeText(lines.joinToString("\n"))
        val original = test.uiAutomation.takeScreenshot() ?: return
        val sanitized = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = android.graphics.Canvas(sanitized)
            canvas.drawColor(android.graphics.Color.DKGRAY)
            for (bounds in masks) {
                if (bounds.intersect(0, 0, original.width, original.height)) {
                    canvas.drawBitmap(original, bounds, bounds, null)
                }
            }
            File(folder, "picker-redacted-failure.png").outputStream().use {
                sanitized.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            original.recycle()
            sanitized.recycle()
        }
        android.util.Log.i("VisionM4Picker", lines.first())
    }

    @Test fun actualRotationCancelsLoadingAndRetainsReviewWithoutDuplicateRequest() {
        val image = fixture()
        val reselected = File(image.parentFile, "vision-rotation-reselected.jpg").also { image.copyTo(it, overwrite = true) }
        val selected = androidx.compose.runtime.mutableStateOf(image.path)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val cancelled = java.util.concurrent.atomic.AtomicBoolean()
        val resumed = java.util.concurrent.atomic.AtomicInteger()
        val orientation = java.util.concurrent.atomic.AtomicInteger()
        val scenario = ui.activityRule.scenario
        var application: android.app.Application? = null
        fun attach(activity: android.app.Activity) {
            val view = androidx.compose.ui.platform.ComposeView(activity).apply {
                id = 0x00ad4201
                setContent {
                    MoneyLensTheme {
                        VisionProductQaScreen(selected.value, {}, {}, {
                            if (attempts.incrementAndGet() == 1) {
                                try {
                                    kotlinx.coroutines.awaitCancellation()
                                } finally {
                                    cancelled.set(true)
                                }
                            }
                            QaVisionOutcome.Available(QaVisionResult("Nhãn xoay QA", "Đồ uống", "qa-drinks", null,
                                null, "SYNTHETIC_FAKE", true, null, null, null, null, "qa-rotation-draft"))
                        }, loadAccount = { fakeAccount })
                    }
                }
            }
            activity.setContentView(view)
        }
        val callback = object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {
                if (activity.javaClass == ComponentActivity::class.java) attach(activity)
            }
            override fun onActivityResumed(activity: android.app.Activity) {
                if (activity.javaClass == ComponentActivity::class.java) {
                    orientation.set(activity.resources.configuration.orientation)
                    resumed.incrementAndGet()
                }
            }
            override fun onActivityStarted(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivityStopped(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        }
        fun rotate(request: Int, expected: Int) {
            val before = resumed.get()
            scenario.onActivity { it.requestedOrientation = request }
            ui.waitUntil(15000) { resumed.get() > before && orientation.get() == expected }
        }
        try {
            scenario.onActivity {
                application = it.application
                application?.registerActivityLifecycleCallbacks(callback)
                orientation.set(it.resources.configuration.orientation)
                attach(it)
            }
            val portrait = android.content.res.Configuration.ORIENTATION_PORTRAIT
            val landscape = android.content.res.Configuration.ORIENTATION_LANDSCAPE
            if (orientation.get() != portrait) {
                rotate(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, portrait)
            }
            awaitReplay()
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.waitUntil(5000) { attempts.get() == 1 }
            rotate(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, landscape)
            ui.waitUntil(5000) { cancelled.get() }
            ui.onNodeWithText("Đã hủy nhận diện").assertExists()
            ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
            assertEquals(1, attempts.get())
            ui.onNodeWithTag("vision-qa-replay").assertIsNotEnabled()
            ui.runOnIdle { selected.value = reselected.path }
            awaitReplay()
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.onNodeWithText("Nhãn xoay QA").assertExists()
            ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
            ui.onNodeWithTag("vision-qa-amount").performScrollTo().performTextInput("12.50")
            rotate(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, portrait)
            ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
            ui.onNodeWithText("Nhãn xoay QA").assertExists()
            ui.onNodeWithText("Đồ uống").assertExists()
            ui.onNodeWithText("Số tiền (USD)").assertExists()
            ui.onNodeWithText("12.50").assertExists()
            assertEquals(2, attempts.get())
        } finally {
            application?.unregisterActivityLifecycleCallbacks(callback)
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
    }

    @Test fun androidWireFaultsAreNotRetriedAndOldSessionCannotApply() {
        val test = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("visionM4Faults") == "true")
        val token = File(test.targetContext.filesDir, "vision-m4-fault.jwt").readText().trim()
        val image = fixture()
        val phase = androidx.compose.runtime.mutableStateOf("timeout")
        val endpoint = "http://127.0.0.1:8082/api/v1/smart-snap/vision-product-qa"

        fun control(path: String, method: String = "GET"): String {
            val link = java.net.URL("$endpoint/$path").openConnection() as java.net.HttpURLConnection
            return try {
                link.requestMethod = method
                link.connectTimeout = 1500
                link.readTimeout = 1500
                link.setRequestProperty("Authorization", "Bearer $token")
                check(link.responseCode in 200..299) { "QA fault control unavailable" }
                link.inputStream.bufferedReader().use { it.readText() }
            } finally {
                link.disconnect()
            }
        }

        fun count(name: String): Int = org.json.JSONObject(control("fault-count/$name")).getInt("count")

        fun begin(name: String) {
            ui.runOnIdle { phase.value = name }
            awaitReplay()
            val before = count(name)
            assertEquals(0, before)
            ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
            ui.waitUntil(8000) { count(name) > 0 }
            assertEquals(1, count(name))
        }

        fun assertManualFallback() {
            ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
            ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
            ui.onNodeWithTag("vision-qa-title").assertExists()
            ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
        }

        ui.runOnUiThread { AuthSessionStore.save(token, "1", "Vision QA", "", 300) }
        try {
            ui.setContent {
                MoneyLensTheme { key(phase.value) {
                    val selected = phase.value
                    VisionProductQaScreen(image.path, {}, {}, { QaVisionRepository.recognize(selected) },
                        loadAccount = { fakeAccount }, createManualDraft = { null }, localEvidence = { null })
                } }
            }
            for (name in listOf("synthetic_503", "timeout", "malformed", "invalid", "category", "empty")) {
                begin(name)
                val label = "Bạn vẫn có thể nhập thông tin chi tiêu nhé!"
                ui.waitUntil(30000) { runCatching { ui.onNodeWithText(label).fetchSemanticsNode() }.isSuccess }
                assertManualFallback()
                assertEquals(1, count(name))
                android.util.Log.i("VisionM4Fault", "$name: one POST, error displayed, image and manual entry retained")
            }

            begin("cancel")
            ui.onNodeWithText("Hủy").performScrollTo().performClick()
            control("fault-release/cancel", "POST")
            ui.onNodeWithText("Đã hủy nhận diện").assertExists()
            ui.onNodeWithText("Unwanted old QA result").assertDoesNotExist()
            assertManualFallback()
            assertEquals(1, count("cancel"))

            begin("old-session")
            ui.runOnUiThread {
                AuthSessionStore.clear()
                AuthSessionStore.save(token, "1", "Vision QA second session", "", 300)
            }
            control("fault-release/old-session", "POST")
            ui.waitUntil(8000) {
                runCatching {
                    ui.onNodeWithTag("vision-qa-manual").assertIsEnabled()
                }.isSuccess
            }
            ui.onNodeWithText("Unwanted old QA result").assertDoesNotExist()
            assertManualFallback()
            assertEquals(1, count("old-session"))
        } finally {
            ui.runOnUiThread { AuthSessionStore.clear() }
        }
    }

    @Test fun homeAndReturnKeepPendingRecognitionAndImage() {
        val test = InstrumentationRegistry.getInstrumentation()
        val scenario = ui.activityRule.scenario
        val gate = CompletableDeferred<Unit>()
        val starts = java.util.concurrent.atomic.AtomicInteger()
        val image = fixture()
        ui.setContent {
            MoneyLensTheme { VisionProductQaScreen(image.path, {}, {}, {
                starts.incrementAndGet()
                gate.await()
                QaVisionOutcome.Available(QaVisionResult("Nhãn nền QA", "Đồ uống", "qa-drinks",
                    null, null, "SYNTHETIC_FAKE", true, null, null, null, null, "qa-home"))
            }, loadAccount = { fakeAccount }) }
        }
        awaitReplay()
        ui.onNodeWithTag("vision-qa-replay").performScrollTo().performClick()
        ui.waitUntil(5000) { starts.get() == 1 }
        test.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
        ui.waitUntil(8000) { scenario.state == Lifecycle.State.CREATED }
        val component = "${test.targetContext.packageName}/androidx.activity.ComponentActivity"
        val descriptor = test.uiAutomation.executeShellCommand("am start -W --activity-reorder-to-front -n $component")
        val result = android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        check(!result.contains("Error")) { "QA activity could not return to foreground" }
        ui.waitUntil(8000) { scenario.state == Lifecycle.State.RESUMED }
        ui.onNodeWithTag("vision-qa-loading").assertExists()
        ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
        gate.complete(Unit)
        ui.onNodeWithText("Nhãn nền QA").assertExists()
        assertEquals(1, starts.get())
    }

    @Test fun hybrid503UsesActualOnDeviceOcrAndP3() = assertLocalHybrid("P3 sau HTTP 503", "hybrid-503-p3")

    @Test fun hybrid429UsesActualOnDeviceOcrAndP3() = assertLocalHybrid("P3 sau HTTP 429", "hybrid-429-p3")

    @Test fun hybridTimeoutOnBlankImageOffersManualEntry() {
        val image = productTextFixture("hybrid-blank.png", blank = true)
        ui.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, { error("unexpected fixture transport") },
                    loadAccount = { fakeAccount }, createManualDraft = { "qa-manual-draft" })
            }
        }
        chooseHybridScenario("P3 sau khi hết thời gian chờ")
        val message = "Bạn vẫn có thể nhập thông tin chi tiêu nhé!"
        ui.waitUntil(15000) { runCatching { ui.onNodeWithText(message).assertExists() }.isSuccess }
        ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
        capture("hybrid-timeout-manual")
        ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
        ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
    }

    private fun assertLocalHybrid(label: String, screenshot: String) {
        val image = productTextFixture("$screenshot.png")
        val allocations = java.util.concurrent.atomic.AtomicInteger()
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, { error("unexpected fixture transport") },
                    loadAccount = { fakeAccount }, createManualDraft = { allocations.incrementAndGet(); "qa-local-draft" })
            }
        }
        chooseHybridScenario(label)
        ui.waitUntil(15000) { runCatching { ui.onNodeWithText("Nhận diện trên thiết bị").assertExists() }.isSuccess }
        ui.onNodeWithContentDescription("Ảnh vật phẩm").assertExists()
        ui.onNodeWithText("Chọn danh mục").assertExists()
        ui.onNodeWithTag("vision-qa-save").assertIsNotEnabled()
        capture(screenshot)
        ui.onNodeWithTag("vision-qa-title").performScrollTo().performTextReplacement("Trà QA đã sửa")
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Trà QA đã sửa").assertExists()
        assertEquals(1, allocations.get())
    }

    private fun chooseHybridScenario(label: String) {
        val menu = ui.onNodeWithText("Chọn dữ liệu giả lập QA")
        ui.waitUntil(10000) { runCatching { menu.assertIsEnabled() }.isSuccess }
        menu.performScrollTo().performClick()
        ui.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun productTextFixture(name: String, blank: Boolean = false): File {
        val test = InstrumentationRegistry.getInstrumentation()
        val image = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        try {
            val canvas = android.graphics.Canvas(image)
            canvas.drawColor(android.graphics.Color.WHITE)
            if (!blank) {
                val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    textSize = 52f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                canvas.drawText("LÁ XANH", 75f, 100f, ink)
                canvas.drawText("Trà sen", 75f, 175f, ink)
                canvas.drawText("250 ml", 75f, 250f, ink)
            }
            return File(test.targetContext.cacheDir, name).also {
                it.outputStream().use { output -> check(image.compress(Bitmap.CompressFormat.PNG, 100, output)) }
            }
        } finally { image.recycle() }
    }

    @Test fun uxUsdDecimalKeyboardDoneAndManualBuddy() {
        val image = fixture()
        ui.setContent {
            MoneyLensTheme {
                VisionProductQaScreen(image.path, {}, {}, { error("manual should not invoke recognition") },
                    loadAccount = { fakeAccount }, createManualDraft = { "qa-manual-draft" })
            }
        }
        ui.onNodeWithText("Sẵn sàng nhận diện").assertExists()
        awaitIme(false)
        ui.onNodeWithTag("vision-qa-manual").performScrollTo().performClick()
        ui.onNodeWithText("Bạn điền thông tin chi tiêu giúp mình nhé!").assertExists()
        awaitIme(false)
        val target = ui.onNodeWithTag("vision-qa-amount")
        ui.waitUntil(10000) { runCatching { target.assertIsEnabled() }.isSuccess }
        target.performScrollTo().performClick()
        awaitIme(true)
        target.performTextInput("12.50")
        awaitIme(true)
        ui.onNodeWithText("$12.50").assertExists()
        capture("ux-usd-decimal")
        target.performImeAction()
        awaitIme(false)
        target.assertIsNotFocused()
        ui.onNodeWithText("12.50").assertExists()
        ui.onNodeWithTag("vision-qa-save").performScrollTo().assertIsNotEnabled()
        capture("ux-usd-done")
    }

    private fun awaitIme(visible: Boolean) {
        ui.waitUntil(10000) {
            var actual: Boolean? = null
            ui.activityRule.scenario.onActivity { activity ->
                actual = androidx.core.view.ViewCompat.getRootWindowInsets(activity.window.decorView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
            actual == visible
        }
    }

    private fun awaitReplay() {
        ui.waitUntil(12000) { runCatching { ui.onNodeWithTag("vision-qa-replay").assertIsEnabled() }.isSuccess }
    }

    private fun fixture(): File {
        val test = InstrumentationRegistry.getInstrumentation()
        val file = File(test.targetContext.cacheDir,"vision02-qa01.jpg")
        test.context.assets.open("vision-02/QA01.jpg").use { input -> file.outputStream().use(input::copyTo) }
        return file
    }

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ui.waitForIdle()
        val context = instrumentation.targetContext
        val arguments = InstrumentationRegistry.getArguments()
        val uxRun = arguments.getString("visionUxEvidence") == "true"
        val evidenceRun = arguments.getString("visionHybridEvidence") == "true"
        val folder = if (uxRun) {
            File(checkNotNull(context.getExternalFilesDir(null)), "vision-04a2-ux")
        } else if (evidenceRun) {
            File(checkNotNull(context.getExternalFilesDir(null)), "vision-04a1-hybrid")
        } else File(context.filesDir, "vision-02-completion-screenshots")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val suffix = if (arguments.getString("visionLargeFont") == "true") "-large-font" else ""
            File(folder,"$name$suffix.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally {
            bitmap.recycle()
        }
    }
}
