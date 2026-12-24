package com.moneylens.app.buddy

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.buddy.ui.BuddyRadialMenu
import com.moneylens.app.buddy.ui.BuddySpritePlayer
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import java.io.File
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class Buddy08aDemoTest {
    @Test fun polishDemo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val holder = BuddyRuntimeHolder.getInstance(context)
        val controller = BuddyStateController(holder.catalog, profile = BuddyAnimationProfile.VIRTUAL_PET)
        val complete = CountDownLatch(1)
        suspend fun capture(name: String) = withContext(Dispatchers.IO) {
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                ?: error("Screenshot unavailable")
            val directory = File(context.getExternalFilesDir(null), "buddy08a").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    var dark by remember { mutableStateOf(false) }
                    var menu by remember { mutableStateOf(false) }
                    var caption by remember { mutableStateOf("Buddy · Light") }
                    val travel by remember(controller) {
                        controller.state.map { it.dockTravelWidths }.distinctUntilChanged()
                    }.collectAsState(initial = 0f)
                    MoneyLensTheme(darkTheme = dark) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val density = LocalDensity.current
                                val sizePx = with(density) { 110.dp.toPx() }
                                val width = constraints.maxWidth.toFloat()
                                val height = constraints.maxHeight.toFloat()
                                val origin = Offset((width - sizePx) * .75f, height * .62f)
                                val point = origin + Offset(travel * sizePx, 0f)
                                Text(caption, Modifier.padding(24.dp), style = MaterialTheme.typography.titleLarge)
                                BuddySpritePlayer(holder.catalog, holder.repository, controller, 110.dp,
                                    Modifier.offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) })
                                if (menu) BuddyRadialMenu(point + Offset(sizePx / 2, sizePx / 2), sizePx,
                                    BuddyQuickAction.entries.associateWith { {} }, { menu = false })
                                LaunchedEffect(Unit) {
                                    controller.updateDockLane(BuddyDockMotion.Lane("demo", -2f, .2f))
                                    delay(1200)
                                    capture("light")
                                    controller.dispatch(BuddyEvent.StartWalk(BuddyDirection.LEFT))
                                    caption = "Buddy · Walk"
                                    delay(4500)
                                    controller.dispatch(BuddyEvent.Tap)
                                    caption = "Buddy · Interaction"
                                    delay(2200)
                                    menu = true
                                    controller.dispatch(BuddyEvent.MenuOpen)
                                    caption = "Buddy · Quick menu"
                                    delay(2500)
                                    menu = false
                                    controller.dispatch(BuddyEvent.MenuClose)
                                    dark = true
                                    caption = "Buddy · Dark"
                                    delay(600)
                                    capture("dark")
                                    delay(1000)
                                    controller.dispatch(BuddyEvent.StartRun(BuddyDirection.RIGHT))
                                    delay(3500)
                                    controller.dispatch(BuddyEvent.StopLocomotion)
                                    delay(3500)
                                    controller.dispatch(BuddyEvent.PetStart)
                                    caption = "Buddy · Pet"
                                    delay(1200)
                                    controller.dispatch(BuddyEvent.PetEnd)
                                    delay(1800)
                                    complete.countDown()
                                }
                            }
                        }
                    }
                }
            }
            assertTrue("Demo timed out", complete.await(45, TimeUnit.SECONDS))
        }
    }
}
