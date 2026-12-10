package xyz.intiluha.thecrag.screenshots

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import xyz.intiluha.thecrag.TheCragApp
import xyz.intiluha.thecrag.domain.WORLD_ID
import xyz.intiluha.thecrag.ui.account.AccountScreen
import xyz.intiluha.thecrag.ui.browse.AreaScreen
import xyz.intiluha.thecrag.ui.favourites.FavouritesScreen
import xyz.intiluha.thecrag.ui.favourites.RemoveAllDialog
import xyz.intiluha.thecrag.ui.logbook.LogbookScreen
import xyz.intiluha.thecrag.ui.route.RouteFactsDialog
import xyz.intiluha.thecrag.ui.route.RouteScreen
import xyz.intiluha.thecrag.ui.theme.TheCragTheme
import java.io.File
import java.time.Duration

/**
 * Renders the README screenshots (`docs/screenshots/`) from the real screens on the data
 * [ScreenshotApp] prepares. Not part of the normal test run: `just screenshots`.
 *
 * A phone of 360x800 dp in dark theme, saved 540 px wide. The map is missing: MapLibre draws
 * with native code that does not run here, so `map.png` comes from an emulator (see CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = ScreenshotApp::class, qualifiers = "w360dp-h800dp-night-xxhdpi")
class ScreenshotTest {
    /** The compose rule starts a bare activity, which the app's manifest does not declare. */
    @get:Rule(order = 0)
    val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = compose.setContent { TheCragTheme(content) }

    /** Waits for [text], then for what loads after it (the topo photos come off other threads). */
    private fun settle(text: String) {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        repeat(15) { Thread.sleep(100); compose.waitForIdle() }
    }

    private fun save(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            File("../docs/screenshots/$name.png"),
            RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5)),
        )
    }

    @Test
    fun world() {
        show { AreaScreen(WORLD_ID, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}) }
        settle("Europe")
        save("world")
    }

    /**
     * The prompt that follows a tick on a route theCrag lacks facts about, for an account that may edit it.
     *
     * A dialog is a window of its own, which the capture above does not see, and Compose's test clock
     * never comes to rest with it open here. So this one is put together by hand: the screen and the
     * dialog window are each drawn to a bitmap and layered as the phone would, with the window's dim between.
     */
    @Test
    fun routeFacts() {
        val graph = TheCragApp.graph(RuntimeEnvironment.getApplication())
        val route = runBlocking { graph.nodes.route(ScreenshotApp.DIRECT) }
        compose.activityRule.scenario.onActivity { a ->
            a.setContent {
                TheCragTheme {
                    RouteScreen(ScreenshotApp.DIRECT, {}, {})
                    RouteFactsDialog(route, graph.routeFacts.missing(route), graph.routeFacts, {}, {})
                }
            }
        }
        saveWithDialog("route-facts")
    }

    /** The confirmation behind "Remove all" in the Offline page's "⋮" menu; captured like [routeFacts]. */
    @Test
    fun offlineRemoveAll() {
        val favourites = TheCragApp.graph(RuntimeEnvironment.getApplication()).favourites
        compose.activityRule.scenario.onActivity { a ->
            a.setContent {
                TheCragTheme {
                    FavouritesScreen {}
                    RemoveAllDialog(favourites.favourites.value.size, favourites.totalBytes(), {}, {})
                }
            }
        }
        saveWithDialog("offline-remove-all")
    }

    /** The screen with the open dialog layered over it as the phone would, see [routeFacts]. */
    private fun saveWithDialog(name: String) {
        repeat(30) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        compose.activityRule.scenario.onActivity { a ->
            val screen = a.window.decorView
            val dialog = ShadowDialog.getLatestDialog().window!!
            val shot = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
            Canvas(shot).apply {
                screen.draw(this)
                drawColor(Color.argb((dialog.attributes.dimAmount * 255).toInt(), 0, 0, 0))
                val box = dialog.decorView
                translate((screen.width - box.width) / 2f, (screen.height - box.height) / 2f)
                box.draw(this)
            }
            File("../docs/screenshots/$name.png").outputStream().use {
                Bitmap.createScaledBitmap(shot, shot.width / 2, shot.height / 2, true).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test
    fun crag() {
        show { AreaScreen(ScreenshotApp.AREA, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}) }
        settle("Topos")
        save("topo")
        // The page itself is the first scrolling thing; the breadcrumb row is another.
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Celine and Julie Go Bolting"))
        settle("Unclimbed")
        save("area")
        compose.onNodeWithText("Unclimbed").performClick()
        settle("Unclimbed")
        save("unclimbed")
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithContentDescription("Filter by grade").performClick()
        compose.onNodeWithText("From").performClick()
        // The crag is graded in Australian grades; the range is set in French ones, the preferred scheme.
        compose.onNodeWithText("7a and harder").performClick()
        compose.onNodeWithText("Up to").performClick()
        compose.onNodeWithText("up to 7b+").performClick()
        settle("Unclimbed")
        save("area-grades")
    }

    @Test
    fun route() {
        show { RouteScreen(ScreenshotApp.ROUTE, {}, {}) }
        settle("Have A Good Flight")
        save("route")
    }

    @Test
    fun logbook() {
        show { LogbookScreen({}, {}) }
        settle("Orestes")
        save("logbook")
    }

    /** The logbook narrowed down: clean ascents of routes graded 6c or harder, which its Australian grades are converted to. */
    @Test
    fun logbookFiltered() {
        show { LogbookScreen({}, {}) }
        settle("Orestes")
        compose.onNodeWithContentDescription("Filters").performClick()
        compose.onNodeWithText("Sends").performClick()
        compose.onNodeWithText("From").performClick()
        compose.onNodeWithText("6c and harder").performScrollTo().performClick()
        settle("5 of 13 ascents")
        save("logbook-filtered")
    }

    /** The Account page, for the preferred grading scheme at its end. */
    @Test
    fun account() {
        show { AccountScreen() }
        settle("Preferred grading scheme")
        compose.onNodeWithText("French").performScrollTo()
        save("account")
    }

    @Test
    fun offline() {
        show { FavouritesScreen {} }
        settle("The Flight Deck")
        save("offline")
    }
}
