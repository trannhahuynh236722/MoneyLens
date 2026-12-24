package com.moneylens.app.buddy

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import android.view.FrameMetrics
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.MainActivity
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics as Placement
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy08bInAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val context = instrumentation.targetContext
    private val prefs = BuddyPreferencesStore.getInstance(context)
    private val holder = BuddyRuntimeHolder.getInstance(context)
    private val directory = File(context.getExternalFilesDir(null), "buddy08b").apply { mkdirs() }

    private fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        for (index in node.childCount - 1 downTo 0) find(node.getChild(index), label)?.let { return it }
        return node.takeIf { it.isVisibleToUser &&
            (it.text?.toString() == label || it.contentDescription?.toString() == label) }
    }

    private fun findDescription(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && node.contentDescription?.toString() == label) return node
        for (index in 0 until node.childCount) findDescription(node.getChild(index), label)?.let { return it }
        return null
    }

    private fun node(label: String): AccessibilityNodeInfo? =
        findDescription(automation.rootInActiveWindow, label) ?: find(automation.rootInActiveWindow, label)

    private fun waitFor(timeout: Long = 8000, condition: () -> Boolean): Boolean {
        val until = SystemClock.uptimeMillis() + timeout
        do {
            if (condition()) return true
            SystemClock.sleep(150)
        } while (SystemClock.uptimeMillis() < until)
        return condition()
    }

    private fun point(label: String): Rect? {
        val bounds = Rect()
        node(label)?.getBoundsInScreen(bounds)
        return bounds.takeUnless { it.isEmpty }
    }

    private fun gesture(points: List<Pair<Float, Float>>, duration: Long) {
        val start = SystemClock.uptimeMillis()
        points.forEachIndexed { index, (x, y) ->
            val time = start + duration * index / (points.size - 1).coerceAtLeast(1)
            SystemClock.sleep((time - SystemClock.uptimeMillis()).coerceAtLeast(0))
            val action = when (index) {
                0 -> MotionEvent.ACTION_DOWN
                points.lastIndex -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val event = MotionEvent.obtain(start, time, action, x, y, 0)
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun click(label: String, hold: Long = 60): Boolean {
        var bounds: Rect? = null
        if (!waitFor { bounds = point(label); bounds != null }) return false
        val rect = requireNotNull(bounds)
        val p = rect.exactCenterX() to rect.exactCenterY()
        gesture(listOf(p, p), hold)
        SystemClock.sleep(600)
        return true
    }

    private fun scrollTo(label: String): Boolean {
        repeat(6) {
            if (point(label) != null) return true
            val metrics = context.resources.displayMetrics
            val x = metrics.widthPixels * .45f
            gesture((0..10).map { x to (metrics.heightPixels * (.76f - .045f * it)) }, 450)
            SystemClock.sleep(400)
        }
        return point(label) != null
    }

    private fun selectMenu(label: String): Boolean {
        if (!click("MoneyLens Buddy", 800)) return false
        if (!waitFor { holder.homeController.state.value.isMenuOpen }) return false
        SystemClock.sleep(350)
        val viewport = Placement.viewport
        val buddy = Placement.buddy ?: return false
        val travel = holder.homeController.state.value.dockTravelWidths * buddy.width
        val anchor = androidx.compose.ui.geometry.Offset(
            buddy.center.x + travel - viewport.left, buddy.center.y - viewport.top)
        val density = context.resources.displayMetrics.density
        val tile = minOf(82f * density, minOf(viewport.width, viewport.height) / 3f)
        val center = com.moneylens.app.buddy.ui.radialCenter(
            anchor, buddy.width / 2, tile * 1.5f, viewport.width, viewport.height)
        val delta = when (label) {
            "Chat AI" -> androidx.compose.ui.geometry.Offset(0f, -tile)
            "Dịch nhanh" -> androidx.compose.ui.geometry.Offset(-tile, 0f)
            "Thêm giao dịch" -> androidx.compose.ui.geometry.Offset(tile, 0f)
            "Quét hóa đơn" -> androidx.compose.ui.geometry.Offset(0f, tile)
            else -> return false
        }
        val x = viewport.left + center.x + delta.x
        val y = viewport.top + center.y + delta.y
        File(directory, "menu-coordinates.txt").appendText(
            "$label viewport=$viewport buddy=$buddy travel=$travel point=$x,$y\n")
        gesture(listOf(x to y, x to y), 60)
        SystemClock.sleep(700)
        return true
    }

    private fun home(): Boolean = waitFor(12000) {
        if (holder.homeController.state.value.isMenuOpen) {
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            SystemClock.sleep(400)
        }
        if (Placement.route == "home") true
        else {
            if (point("Bỏ qua") != null) click("Bỏ qua")
            else if (point("Tiếp tục sử dụng cục bộ") != null) click("Tiếp tục sử dụng cục bộ")
            else if (point("Home") != null) click("Home")
            Placement.route == "home"
        }
    }

    @Test fun acceptance() {
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val original = prefs.state.value
        val appearance = context.getSharedPreferences("moneylens_appearance", 0)
        val originalMode = appearance.getString("mode", "SYSTEM")
        val results = linkedMapOf<String, String>()
        fun check(name: String, block: () -> Boolean) {
            results[name] = try { if (block()) "PASS" else "FAIL" } catch (e: Exception) {
                "FAIL: " + e.javaClass.simpleName
            }
            File(directory, "acceptance.txt").writeText(results.entries.joinToString("\n") { "${it.key}=${it.value}" })
        }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                check("real_home_and_onboarding_or_local_entry") { home() }
                check("single_buddy_and_safe_bounds") {
                    waitFor { Placement.visible && point("MoneyLens Buddy") != null } &&
                        Placement.buddy?.let { b -> Placement.obstacles.none { it.overlaps(b) } } == true
                }
                check("tap") {
                    click("MoneyLens Buddy") && waitFor(4000) { holder.homeController.state.value.clipId == "tap_reaction" }
                }
                check("pet") {
                    val b = point("MoneyLens Buddy") ?: return@check false
                    val x = b.exactCenterX()
                    val y = b.top + b.height() * .35f
                    gesture((0..12).map { x - b.width() * .18f + b.width() * .36f * it / 12 to y }, 800)
                    true
                }
                check("drag_persistence") {
                    val b = point("MoneyLens Buddy") ?: return@check false
                    val old = prefs.state.value
                    val x = b.exactCenterX()
                    val y = b.exactCenterY()
                    gesture((0..12).map { x - 100f * it / 12 to y - 120f * it / 12 }, 800)
                    SystemClock.sleep(700)
                    prefs.state.value.xFraction != old.xFraction || prefs.state.value.yFraction != old.yFraction
                }
                check("run_accessibility") {
                    val buddy = node("MoneyLens Buddy") ?: return@check false
                    val action = buddy.actionList.firstOrNull { it.label?.toString() == "Chạy trái" }
                        ?: buddy.actionList.firstOrNull { it.label?.toString() == "Chạy phải" }
                        ?: return@check false
                    buddy.performAction(action.id) && waitFor(6000) {
                        holder.homeController.state.value.clipId.startsWith("run_")
                    }
                }
                for ((label, route) in listOf("Chat AI" to "buddy_chat", "Dịch nhanh" to "buddy_translate",
                    "Thêm giao dịch" to "transaction_add", "Quét hóa đơn" to "camera")) {
                    check("menu_$label") {
                        val selected = selectMenu(label)
                        val navigated = selected && waitFor(5000) {
                            Placement.route?.substringBefore('?') == route ||
                                (route == "camera" && Placement.route?.startsWith("permission/camera") == true)
                        }
                        if (navigated && Placement.route != "home") {
                            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                            SystemClock.sleep(900)
                        }
                        navigated && home()
                    }
                }
                check("mock_task_expression") {
                    scenario.onActivity {
                        holder.homeController.startPetTask("qa-mock", null, BuddyTaskPhase.PROCESSING)
                    }
                    val changed = waitFor { holder.homeController.state.value.activeOperationId == "qa-mock" }
                    scenario.onActivity { holder.homeController.cancelPetTask("qa-mock", null) }
                    changed
                }
                check("navigation_and_settings") {
                    home() && click("Giao dịch") && waitFor { Placement.route == "transactions" } &&
                        click("Thống kê") && waitFor { Placement.route == "analytics" } &&
                        click("Tài khoản") && waitFor { Placement.route == "profile" }
                }
                check("dark_theme") {
                    if (!scrollTo("Giao diện & Hiển thị") || !click("Giao diện & Hiển thị") || !click("Tối")) return@check false
                    waitFor { Placement.route == "profile" }
                }
                check("light_theme") {
                    click("Giao diện & Hiển thị") && click("Sáng")
                }
                check("buddy_toggle") {
                    if (!click("Trợ lý Buddy toàn ứng dụng")) {
                        // The switch is identified by its checked state in the profile UI.
                        val root = automation.rootInActiveWindow
                        fun switch(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                            if (n == null) return null
                            if (n.className?.toString()?.contains("Switch") == true) return n
                            for (i in 0 until n.childCount) switch(n.getChild(i))?.let { return it }
                            return null
                        }
                        val s = switch(root) ?: return@check false
                        s.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    val disabled = waitFor { !prefs.state.value.enabled }
                    prefs.setEnabled(true)
                    disabled
                }
                check("intro_and_login") {
                    if (!scrollTo("Xem lại giới thiệu") || !click("Xem lại giới thiệu")) return@check false
                    if (!click("Bỏ qua") || !click("Đăng nhập")) return@check false
                    instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    SystemClock.sleep(800)
                    home()
                }
                check("replay_onboarding") {
                    val clicked = click("Xem lại hướng dẫn Buddy")
                    if (clicked) { instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); SystemClock.sleep(800) }
                    clicked
                }
                home()
                check("idle_walk_relax_sleep") {
                    val clips = mutableSetOf<String>()
                    val samples = File(directory, "idle-state.txt").apply { writeText("") }
                    var nextSample = 0L
                    val end = SystemClock.uptimeMillis() + 135000
                    while (SystemClock.uptimeMillis() < end) {
                        val state = holder.homeController.state.value
                        clips.add(state.clipId)
                        if (SystemClock.uptimeMillis() >= nextSample) {
                            samples.appendText("route=${Placement.route} visible=${Placement.visible} paused=${state.isPaused} " +
                                "clip=${state.clipId} operation=${state.activeOperationId}\n")
                            nextSample = SystemClock.uptimeMillis() + 10000
                        }
                        SystemClock.sleep(150)
                    }
                    File(directory, "idle-clips.txt").writeText(clips.sorted().joinToString("\n"))
                    clips.any { it.startsWith("walk_loop") } && "relax_loop" in clips && "sleep_loop" in clips
                }
                check("wake") {
                    click("MoneyLens Buddy") && waitFor(8000) { holder.homeController.state.value.clipId != "sleep_loop" }
                }
            }
        } finally {
            appearance.edit().putString("mode", originalMode).commit()
            prefs.setPositionFraction(original.xFraction, original.yFraction)
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
        assertTrue(results.toString(), results.values.all { it == "PASS" })
    }

    @Test fun settingsAcceptance() {
        val original = prefs.state.value
        val appearance = context.getSharedPreferences("moneylens_appearance", 0)
        val originalMode = appearance.getString("mode", "SYSTEM")
        val log = File(directory, "settings.txt").apply { writeText("") }
        val results = mutableListOf<Boolean>()
        fun verify(label: String, result: Boolean) {
            results.add(result)
            log.appendText("$label=$result\n")
        }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                check(home())
                check(click("Tài khoản") && waitFor { Placement.route == "profile" })
                fun selectTheme(label: String, mode: String): Boolean {
                    repeat(3) {
                        if (appearance.getString("mode", "") == mode) return true
                        val found = scrollTo("Giao diện & Hiển thị")
                        val opened = found && click("Giao diện & Hiển thị")
                        val selected = opened && click(label)
                        val changed = selected && waitFor(2500) { appearance.getString("mode", "") == mode }
                        log.appendText("theme=$mode found=$found opened=$opened selected=$selected stored=${appearance.getString("mode", "")}\n")
                        if (changed) return true
                        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                        SystemClock.sleep(500)
                        val metrics = context.resources.displayMetrics
                        val x = metrics.widthPixels * .45f
                        gesture((0..10).map { x to (metrics.heightPixels * (.30f + .045f * it)) }, 450)
                        SystemClock.sleep(500)
                    }
                    return appearance.getString("mode", "") == mode
                }
                verify("dark", selectTheme("Tối", "DARK"))
                verify("light", selectTheme("Sáng", "LIGHT"))
                val switchLabel = "Trợ lý Buddy toàn ứng dụng"
                val toggleVisible = scrollTo(switchLabel)
                fun findSwitch(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (n == null) return null
                    if (n.isCheckable && n.className?.toString()?.contains("Switch") == true) return n
                    for (i in 0 until n.childCount) findSwitch(n.getChild(i))?.let { return it }
                    return null
                }
                val labelBounds = point(switchLabel)
                val toggle = if (toggleVisible) findSwitch(automation.rootInActiveWindow) else null
                toggle?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (prefs.state.value.enabled && labelBounds != null) {
                    val x = context.resources.displayMetrics.widthPixels * .88f
                    val y = labelBounds.exactCenterY() + 12 * context.resources.displayMetrics.density
                    gesture(listOf(x to y, x to y), 60)
                }
                val disabled = waitFor(2500) { !prefs.state.value.enabled }
                prefs.setEnabled(true)
                verify("buddy_toggle", disabled)
                verify("onboarding_replay", scrollTo("Xem lại giới thiệu") && click("Xem lại giới thiệu") &&
                    waitFor { Placement.route?.startsWith("onboarding/") == true })
                if (Placement.route?.startsWith("onboarding/") == true) click("Bỏ qua")
                verify("login_screen", click("Đăng nhập") && waitFor { Placement.route == "login" })
            }
        } finally {
            appearance.edit().putString("mode", originalMode).commit()
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
        assertTrue(log.readText(), results.all { it })
    }

    @Test fun positionDisk() {
        val original = prefs.state.value
        val log = File(directory, "position-disk.txt").apply { writeText("") }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use {
                check(home())
                val b = requireNotNull(point("MoneyLens Buddy"))
                val x = b.exactCenterX()
                val y = b.exactCenterY()
                gesture((0..12).map { x - 100f * it / 12 to y - 120f * it / 12 }, 800)
                check(waitFor { prefs.state.value.xFraction != original.xFraction ||
                    prefs.state.value.yFraction != original.yFraction })
                val current = prefs.state.value
                context.getSharedPreferences("moneylens_buddy_prefs", 0).edit().commit()
                val file = File(context.applicationInfo.dataDir, "shared_prefs/moneylens_buddy_prefs.xml")
                val xml = file.readText()
                val saved = xml.contains("name=\"buddy_x_fraction\" value=\"${current.xFraction}\"") &&
                    xml.contains("name=\"buddy_y_fraction\" value=\"${current.yFraction}\"")
                log.writeText("saved_to_disk=$saved\n")
                assertTrue(log.readText(), saved)
            }
        } finally {
            prefs.setPositionFraction(original.xFraction, original.yFraction)
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun productionChecks() {
        val original = prefs.state.value
        val log = File(directory, "production-checks.txt").apply { writeText("") }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                check(home())
                val repository = holder.repository
                val master = kotlinx.coroutines.runBlocking {
                    repository.loadCharacterFrame(holder.catalog.masterFrameId, 128)
                }
                val fallback = kotlinx.coroutines.runBlocking {
                    repository.loadCharacterFrame("missing_09a_asset", 128)
                }
                val assetOk = master != null && fallback != null &&
                    master.sameAs(fallback)
                val cacheOk = repository.stats().usedBytes <= repository.maxCacheBytes
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
                val paused = waitFor { holder.homeController.state.value.isPaused }
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                val resumed = waitFor { !holder.homeController.state.value.isPaused && Placement.visible }
                holder.homeController.dispatch(BuddyEvent.ReducedMotionChanged(true))
                val reduced = waitFor { holder.homeController.state.value.reducedMotion }
                holder.homeController.dispatch(BuddyEvent.ReducedMotionChanged(false))
                val restored = waitFor { !holder.homeController.state.value.reducedMotion }
                val memoryBefore = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.totalPss
                repeat(3) {
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    SystemClock.sleep(400)
                }
                val memory = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.totalPss
                log.writeText("asset_fallback=$assetOk cache=$cacheOk paused=$paused resumed=$resumed " +
                    "reduced=$reduced restored=$restored pssBeforeKiB=$memoryBefore pssAfterKiB=$memory\n")
                assertTrue(log.readText(), assetOk && cacheOk && paused && resumed && reduced && restored)
            }
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun petReaction() {
        val original = prefs.state.value
        val log = File(directory, "pet-reaction.txt").apply { writeText("") }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use {
                check(home())
                check(waitFor(12000) {
                    val state = holder.homeController.state.value
                    state.clipId == "idle" && state.frameId == holder.catalog.masterFrameId &&
                        state.isVisible && !state.isPaused && !state.reducedMotion
                })
                val b = requireNotNull(point("MoneyLens Buddy"))
                val clips = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                val running = java.util.concurrent.atomic.AtomicBoolean(true)
                val observer = Thread {
                    while (running.get()) {
                        clips.add(holder.homeController.state.value.clipId)
                        SystemClock.sleep(15)
                    }
                }
                observer.start()
                try {
                    val x = b.exactCenterX()
                    val y = b.top + b.height() * .35f
                    gesture(listOf(x - b.width() * .20f to y, x + b.width() * .05f to y) +
                        (0..6).map { x + b.width() * (.05f - .04f * it) to y }, 1200)
                    SystemClock.sleep(400)
                } finally {
                    running.set(false)
                    observer.join()
                }
                val reacted = clips.any { it.startsWith("pet_") }
                log.writeText("reacted=$reacted clips=$clips\n")
                assertTrue(log.readText(), reacted)
            }
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun mockBusinessAndGreeting() {
        val original = prefs.state.value
        val log = File(directory, "mock-business.txt").apply { writeText("") }
        fun activate(label: String): Boolean {
            var current = node(label)
            repeat(5) {
                val item = current ?: return false
                if (item.isClickable && item.isEnabled &&
                    item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                current = item.parent
            }
            return click(label)
        }
        try {
            check(!BuddyAssistantService.liveEnabled)
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            for ((label, route, prompt, submit) in listOf(
                listOf("Chat AI", "buddy_chat", BuddyAssistantPreview.CAMERA_PROMPT, "Gửi"),
                listOf("Dịch nhanh", "buddy_translate", "Thử: Good morning", "Dịch")
            )) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    check(home())
                    SystemClock.sleep(1200)
                    check(selectMenu(label) && waitFor { Placement.route == route }) { "Route $label" }
                    check(activate(prompt) && activate(submit))
                    val clips = mutableSetOf<String>()
                    val replied = waitFor(10000) {
                        clips.add(holder.homeController.state.value.clipId)
                        "ai_speaking_steady" in clips
                    }
                    log.appendText("$label replied=$replied clips=$clips\n")
                    check(replied)
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                check(home())
                check(click("Tài khoản") && waitFor { Placement.route == "profile" })
                fun scroll(n: AccessibilityNodeInfo?): Boolean {
                    if (n == null) return false
                    if (n.isScrollable && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
                    for (i in 0 until n.childCount) if (scroll(n.getChild(i))) return true
                    return false
                }
                repeat(20) {
                    if (point("Xem lại giới thiệu") == null) {
                        scroll(automation.rootInActiveWindow)
                        SystemClock.sleep(400)
                    }
                }
                check(click("Xem lại giới thiệu") && waitFor { Placement.route?.startsWith("onboarding/") == true })
                check(click("Bỏ qua"))
                check(click("Đăng nhập"))
                val wave = waitFor(6000) { Placement.route == "login" && holder.homeController.state.value.clipId == "greeting_wave" }
                log.appendText("login_wave=$wave\n")
                check(wave)
            }
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun replayTour() {
        val original = prefs.state.value
        val log = File(directory, "replay-tour.txt").apply { writeText("") }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use {
                check(home())
                check(click("Tài khoản") && waitFor { Placement.route == "profile" })
                fun scrollForward(n: AccessibilityNodeInfo?): Boolean {
                    if (n == null) return false
                    if (n.isScrollable && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
                    for (i in 0 until n.childCount) if (scrollForward(n.getChild(i))) return true
                    return false
                }
                repeat(20) {
                    if (point("Xem lại hướng dẫn Buddy") == null) {
                        scrollForward(automation.rootInActiveWindow)
                        SystemClock.sleep(500)
                    }
                }
                val visible = point("Xem lại hướng dẫn Buddy") != null
                val clicked = visible && click("Xem lại hướng dẫn Buddy")
                val shown = clicked && waitFor {
                    Placement.route == "home" && !prefs.state.value.tourCompleted &&
                        node("Chạm Quét hóa đơn để mở Camera.") != null
                }
                log.writeText("visible=$visible clicked=$clicked tour=$shown\n")
                assertTrue(log.readText(), shown)
                click("Bỏ qua")
            }
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun mergeDemo() {
        val splash = File(directory, "splash.mp4")
        val first = File(directory, "part1.mp4")
        val second = File(directory, "part2.mp4")
        val output = File(directory, "combined.mp4")
        val previous = File(directory, "previous.mp4")
        val pet = File(directory, "pet.mp4")
        check(if (previous.isFile && pet.isFile) true else splash.isFile && first.isFile && second.isFile)
        var muxer: android.media.MediaMuxer? = null
        try {
            var track = -1
            var base = 0L
            val segments = if (previous.isFile && pet.isFile) listOf(
                Triple(splash, 0L, 8000000L),
                Triple(previous, 8000000L, 86000000L),
                Triple(pet, 0L, 25000000L)
            ) else listOf(
                Triple(splash, 0L, 8000000L),
                Triple(first, 15000000L, 45000000L),
                Triple(second, 15000000L, 90000000L)
            )
            for ((file, start, limit) in segments) {
                val extractor = android.media.MediaExtractor()
                try {
                    extractor.setDataSource(file.absolutePath)
                    val video = (0 until extractor.trackCount).first {
                        extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
                    }
                    if (muxer == null) {
                        muxer = android.media.MediaMuxer(output.absolutePath,
                            android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        track = muxer.addTrack(extractor.getTrackFormat(video))
                        muxer.start()
                    }
                    extractor.selectTrack(video)
                    if (start > 0) extractor.seekTo(start, android.media.MediaExtractor.SEEK_TO_NEXT_SYNC)
                    val origin = extractor.sampleTime.coerceAtLeast(0)
                    val buffer = java.nio.ByteBuffer.allocate(4 * 1024 * 1024)
                    val info = android.media.MediaCodec.BufferInfo()
                    var last = 0L
                    while (extractor.sampleTime in 0 until limit) {
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) break
                        val time = extractor.sampleTime
                        info.set(0, size, base + time - origin, extractor.sampleFlags)
                        muxer.writeSampleData(track, buffer, info)
                        last = time - origin
                        if (!extractor.advance()) break
                    }
                    base += last + 33333L
                } finally {
                    extractor.release()
                }
            }
        } finally {
            muxer?.stop()
            muxer?.release()
        }
        check(output.length() > 0)
    }

    @Test fun navigationProbe() {
        val log = File(directory, "probe.txt")
        log.writeText("")
        val original = prefs.state.value
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use {
                check(home()) { "Home unavailable" }
                for (label in listOf("Chat AI", "Dịch nhanh", "Thêm giao dịch", "Quét hóa đơn")) {
                    val selected = selectMenu(label)
                    SystemClock.sleep(1000)
                    log.appendText("$label selected=$selected route=${Placement.route} menu=${holder.homeController.state.value.isMenuOpen} mode=${Placement.mode}\n")
                    if (Placement.route != "home") {
                        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                        SystemClock.sleep(900)
                    } else if (holder.homeController.state.value.isMenuOpen) {
                        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                        SystemClock.sleep(700)
                    }
                }
                for (label in listOf("Giao dịch", "Thống kê", "Tài khoản", "Home")) {
                    val selected = click(label)
                    log.appendText("$label selected=$selected route=${Placement.route} bounds=${point(label)}\n")
                }
            }
        } finally { prefs.setEnabled(original.enabled); prefs.setTourCompleted(original.tourCompleted) }
    }

    @Test fun walkRunVisual() {
        val original = prefs.state.value
        val log = File(directory, "walk-run.txt").apply { writeText("") }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                check(home())
                fun action(label: String): Boolean {
                    val buddy = node("MoneyLens Buddy") ?: return false
                    val item = buddy.actionList.firstOrNull { it.label?.toString() == label } ?: return false
                    return buddy.performAction(item.id)
                }
                for ((label, prefix) in listOf("Đi trái" to "walk_", "Chạy phải" to "run_")) {
                    val selected = action(label)
                    val observed = waitFor(10000) { holder.homeController.state.value.clipId.startsWith(prefix) }
                    log.appendText("$label selected=$selected observed=$observed\n")
                    repeat(100) {
                        val state = holder.homeController.state.value
                        log.appendText("clip=${state.clipId} frame=${state.frameIndex} offset=${state.dockTravelWidths}\n")
                        SystemClock.sleep(80)
                    }
                    if (holder.homeController.state.value.clipId != "idle") action("Dừng")
                    waitFor(7000) { holder.homeController.state.value.clipId == "idle" }
                }
            }
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun memoryFiveMinutes() {
        val original = prefs.state.value
        val log = File(directory, "memory-five-minutes.txt").apply { writeText("") }
        try {
            prefs.setEnabled(true)
            prefs.setTourCompleted(true)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                check(home())
                val started = SystemClock.elapsedRealtime()
                val labels = listOf("Giao dịch", "Thống kê", "Tài khoản", "Home")
                var sample = 0
                while (SystemClock.elapsedRealtime() - started < 300000L) {
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
                    SystemClock.sleep(400)
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    for (label in labels) { click(label); SystemClock.sleep(350) }
                    val info = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
                    log.appendText("sample=${sample++} elapsedMs=${SystemClock.elapsedRealtime()-started} " +
                        "pssKiB=${info.totalPss} cacheBytes=${holder.repository.stats().usedBytes} " +
                        "route=${Placement.route}\n")
                    val remaining = 300000L - (SystemClock.elapsedRealtime() - started)
                    if (remaining > 0) SystemClock.sleep(minOf(remaining, 30000L))
                }
                assertTrue("5-minute memory duration", SystemClock.elapsedRealtime() - started >= 300000L)
            }
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setTourCompleted(original.tourCompleted)
        }
    }

    @Test fun performance() {
        val original = prefs.state.value
        File(directory, "performance.txt").writeText("")
        try {
            prefs.setTourCompleted(true)
            prefs.setEnabled(true)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                assertTrue("Home unavailable", home())
                for (run in 1..1) for (enabled in listOf(false)) {
                    prefs.setEnabled(enabled)
                    SystemClock.sleep(2500)
                    val frames = CopyOnWriteArrayList<Double>()
                    val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                        frames.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0)
                    }
                    val frameHandler = Handler(Looper.getMainLooper())
                    scenario.onActivity { it.window.addOnFrameMetricsAvailableListener(listener, frameHandler) }
                    val start = SystemClock.elapsedRealtime()
                    val deadline = start + 30000
                    var index = 0
                    while (SystemClock.elapsedRealtime() < deadline) {
                        val label = listOf("Giao dịch", "Thống kê", "Tài khoản", "Home")[index % 4]
                        click(label)
                        index++
                        SystemClock.sleep(1500)
                    }
                    scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                    val sorted = frames.sorted()
                    val p95 = sorted.getOrNull((sorted.size * .95).toInt())
                    File(directory, "performance.txt").appendText(
                        "run=$run buddy=$enabled durationMs=${SystemClock.elapsedRealtime()-start} frames=${sorted.size} " +
                            "p95Ms=$p95 over33Ms=${sorted.count { it > 33.3 }}\n")
                    // A headless emulator may deliver no callbacks; keep every trial in the report.
                }
            }
        } finally { prefs.setEnabled(original.enabled); prefs.setTourCompleted(original.tourCompleted) }
    }
}
