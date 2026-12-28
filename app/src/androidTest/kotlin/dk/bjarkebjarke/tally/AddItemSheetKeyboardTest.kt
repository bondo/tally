package dk.bjarkebjarke.tally

import android.app.Instrumentation
import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.openlist.AddItemSheet
import dk.bjarkebjarke.tally.openlist.AddItemSheetActions
import dk.bjarkebjarke.tally.openlist.AddItemSheetState
import dk.bjarkebjarke.tally.openlist.ItemFieldsState
import dk.bjarkebjarke.tally.openlist.ItemSheetText
import dk.bjarkebjarke.tally.testing.android.PollClock
import dk.bjarkebjarke.tally.testing.android.WINDOW_DUMP_COMMAND
import dk.bjarkebjarke.tally.testing.android.closeErrorDialogs
import dk.bjarkebjarke.tally.testing.android.keyboardFacts
import dk.bjarkebjarke.tally.testing.android.keyboardLogSince
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * M2-94.5 (docs/proposals/animation-testing.md sections 2 and 3, bug #958): the test that would have caught the Add
 * item sheet rising in two steps. Only the emulator has the real soft keyboard and its insets animation, and they run
 * on the real clock, so this test uses no Compose test rule (the rule installs its test clock for every composition
 * in the process): it launches a plain activity with [ActivityScenario], taps through the instrumentation and samples
 * per real frame with a [Choreographer] callback.
 *
 * The host is the debug manifest's `ComponentActivity` showing the real [AddItemSheet] behind a full-screen tap
 * target worded "Add item", not `MainActivity`: the row's path through `MainActivity` needs a signed-in, verified
 * account with a household and a list, which no test on the emulator suite builds yet, and the sheet's window,
 * `imePadding()`, slide and focus request are all the sheet's own.
 *
 * Per frame, from the tap until the keyboard has settled, the test reads the dialog window's keyboard inset and the
 * sheet's bounds (from the semantics of the dialog's root, with the slide included) and asserts:
 * - the sheet's top only moves up (one pixel of rounding is allowed: layout and bounds are whole pixels);
 * - the sheet never sits still under the keyboard for [STALL_MILLIS] or more (its top unmoving and its bottom below
 *   the keyboard's top): the sheet of #958 stopped after its slide and caught up with the keyboard later. A sheet
 *   still sliding in from below the screen edge is partly under the keyboard on purpose, but its top moves, so it is
 *   not a stall. The test slows Compose's animations ([SLIDE_SCALE]) so that the slide outlasts the keyboard's start,
 *   and starts the keyboard's process first, because without both the keyboard begins after the slide has ended and
 *   the old and the fixed sheet look the same (measured on the ui job against the ModalBottomSheet of #958);
 * - the sheet ends above the keyboard.
 * Precondition, failing and never skipped: the soft keyboard shows (inset above 0 at the end). The emulator runner
 * turns animations off, so the setup turns the three scales to 1 and shows the soft keyboard with a hardware
 * keyboard attached, and the teardown restores what the setup changed.
 * A system error dialog holds the window focus, and a window without it gets no keyboard (M2-306.1, #1587: the CI
 * emulator's launcher had stopped responding). The setup keeps new ones from showing and closes one already up.
 * A warm-up that fails says why it can (M2-306, #1587): the window focus, the input method and window manager state
 * and the keyboard's log.
 * No assertion counts frames (a slow CI emulator drops frames); the loop ends when the samples stop changing, which
 * is a stop condition and not an assertion.
 */
@RunWith(AndroidJUnit4::class)
class AddItemSheetKeyboardTest {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val roots = CopyOnWriteArrayList<ViewRootForTest>()
    private val saved = mutableMapOf<Setting, String>()
    private var closedDialogs = emptySet<String>()

    private class Setting(
        val namespace: String,
        val key: String,
    )

    /** Compose's own animations (the sheet's slide) run [SLIDE_SCALE] times slower; the keyboard keeps its speed. */
    private fun valueFor(setting: Setting): String =
        when (setting) {
            HARDWARE_KEYBOARD, HIDE_ERROR_DIALOGS -> "1"
            SETTINGS[2] -> SLIDE_SCALE.toString()
            else -> "1.0"
        }

    @Before
    fun setUp() {
        SETTINGS.forEach { setting ->
            saved[setting] = shell("settings get ${setting.namespace} ${setting.key}").trim()
            shell(
                "settings put ${setting.namespace} ${setting.key} ${valueFor(setting)}",
            )
        }
        // After the settings, so that hide_error_dialogs keeps another dialog from following the closed one.
        closedDialogs = closeErrorDialogs(::shell, context.packageName, deviceClock)
        @OptIn(InternalComposeUiApi::class)
        ViewRootForTest.onViewCreatedCallback = { roots += it }
    }

    @After
    fun tearDown() {
        @OptIn(InternalComposeUiApi::class)
        ViewRootForTest.onViewCreatedCallback = null
        saved.forEach { (setting, value) ->
            if (value == "null") {
                shell("settings delete ${setting.namespace} ${setting.key}")
            } else {
                shell("settings put ${setting.namespace} ${setting.key} $value")
            }
        }
    }

    @Test
    fun theSheetRisesOnceWithTheKeyboardAndIsNeverCoveredByIt() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val warm = mutableStateOf(false)
            scenario.onActivity { activity ->
                activity.enableEdgeToEdge()
                activity.setContent { Host(warm.value) }
            }
            instrumentation.waitForIdleSync()
            warmUpKeyboard(scenario, warm)
            val title = context.getString(R.string.item_sheet_add_title)
            val sampler = FrameSampler(roots, title)
            instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(sampler) }
            tapScreenCentre()
            val settled = awaitSettled(sampler)
            sampler.stop()

            val frames = sampler.samples.filter { it.sheet != null }
            assertTrue("the sheet never showed in ${sampler.samples.size} frames", frames.isNotEmpty())
            val last = sampler.samples.last()
            assertTrue(
                "the soft keyboard did not show: inset ${last.keyboardInset}, settled $settled (precondition)",
                settled && last.keyboardInset > 0,
            )
            assertTopOnlyMovesUp(frames)
            assertNeverStalledUnderTheKeyboard(frames)
            val end = frames.last().sheet!!
            assertTrue(
                "the sheet ends with its bottom ${end.bottom} below the keyboard top ${frames.last().keyboardTop}",
                end.bottom <= frames.last().keyboardTop + ROUNDING_PX,
            )
        }
    }

    private fun assertTopOnlyMovesUp(frames: List<Sample>) {
        frames.zipWithNext().forEachIndexed { i, (before, after) ->
            assertTrue(
                "frame ${i + 1}: the sheet's top went down from ${before.sheet!!.top} to ${after.sheet!!.top}; " +
                    "tops ${frames.map { it.sheet!!.top }}",
                after.sheet.top <= before.sheet.top + ROUNDING_PX,
            )
        }
    }

    private fun trace(frames: List<Sample>): String {
        val first = frames.first().timeMillis
        return frames
            .filter { it.keyboardInset > 0 }
            .take(TRACE_FRAMES)
            .joinToString(" ") { "${it.timeMillis - first}:${it.sheet!!.bottom}/${it.keyboardTop}" }
    }

    /**
     * #958: the sheet sat still under the keyboard and caught up later. A frame is stalled when the sheet's top has
     * not moved and its bottom is below the keyboard top; the sheet fails if that lasts [STALL_MILLIS]. A sheet that
     * is still sliding in, or following the keyboard, moves its top every frame and is never stalled, even while part
     * of it is under the keyboard on purpose. The inset is read from the window's last dispatch, which can run a frame
     * ahead of the layout that applies it, so a frame's sheet is compared with the previous frame's keyboard top.
     */
    private fun assertNeverStalledUnderTheKeyboard(frames: List<Sample>) {
        var since: Sample? = null
        frames.zipWithNext().forEach { (before, after) ->
            val still = abs(after.sheet!!.top - before.sheet!!.top) <= ROUNDING_PX
            val covered = after.sheet.bottom > before.keyboardTop + ROUNDING_PX
            since = if (still && covered) since ?: before else null
            val start = since
            assertTrue(
                "from ${start?.timeMillis} to ${after.timeMillis} ms the sheet's top stood at ${after.sheet.top}, " +
                    "its bottom ${after.sheet.bottom} below the keyboard top ${before.keyboardTop}; frames with the " +
                    "keyboard (ms:sheet bottom/keyboard top): ${trace(frames)}",
                start == null || after.timeMillis - start.timeMillis < STALL_MILLIS,
            )
        }
    }

    /** True when the last [SETTLE_FRAMES] frames hold the same sheet top and keyboard inset, with the keyboard up. */
    private fun awaitSettled(sampler: FrameSampler): Boolean {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MILLIS
        while (SystemClock.uptimeMillis() < deadline) {
            val tail = sampler.samples.takeLast(SETTLE_FRAMES)
            if (tail.size == SETTLE_FRAMES && isSettled(tail)) return true
            Thread.sleep(POLL_MILLIS)
        }
        return false
    }

    /**
     * A cold keyboard process takes over half a second to start on the CI emulator, after the 300 ms slide has ended,
     * so the two would never overlap and the test could not tell the sheets of #958 from the fixed one. Showing and
     * hiding the keyboard once on a focused field first starts it, so it shows within a frame or two of the focus.
     */
    private fun warmUpKeyboard(
        scenario: ActivityScenario<ComponentActivity>,
        warm: MutableState<Boolean>,
    ) {
        val since = System.currentTimeMillis()
        var focusAtStart = false
        scenario.onActivity {
            focusAtStart = it.hasWindowFocus()
            warm.value = true
        }
        val facts = { keyboardReport(scenario, since, focusAtStart) }
        awaitHostKeyboard(scenario, facts) { it > 0 }
        scenario.onActivity { activity ->
            WindowCompat
                .getInsetsController(
                    activity.window,
                    activity.window.decorView,
                ).hide(WindowInsetsCompat.Type.ime())
            warm.value = false
        }
        awaitHostKeyboard(scenario, facts) { it == 0 }
        Thread.sleep(WARM_DOWN_MILLIS)
    }

    private fun awaitHostKeyboard(
        scenario: ActivityScenario<ComponentActivity>,
        facts: () -> String,
        until: (Int) -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MILLIS
        var inset = -1
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity { inset = hostKeyboardInset(it) }
            if (until(inset)) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError(
            "the warm-up keyboard did not reach the wanted state, inset $inset (precondition)\n${facts()}",
        )
    }

    /** M2-306 (#1587): read only when the warm-up failed. A failed read must not replace the failure. */
    private fun keyboardReport(
        scenario: ActivityScenario<ComponentActivity>,
        since: Long,
        focusAtStart: Boolean,
    ): String {
        var host = "not read"
        runCatching {
            scenario.onActivity { activity ->
                val focused = activity.currentFocus
                val input = activity.getSystemService(InputMethodManager::class.java)
                host = "window focus when the field was added $focusAtStart, now ${activity.hasWindowFocus()}, " +
                    "focused view ${focused?.javaClass?.simpleName}, " +
                    "input method active on it ${focused != null && input.isActive(focused)}, " +
                    "accepting text ${input.isAcceptingText}, error dialogs closed $closedDialogs"
            }
        }.onFailure { host = "not read: ${it.message}" }
        val read = { command: String -> runCatching { shell(command) }.getOrElse { "not read: ${it.message}" } }
        // -t: a dumpsys that hangs gives up after 5 s and cannot hold back the failure.
        val inputMethod = read("dumpsys -t 5 input_method")
        return keyboardFacts(host, inputMethod, read(WINDOW_DUMP_COMMAND), read(keyboardLogSince(since)))
    }

    private fun hostKeyboardInset(activity: ComponentActivity): Int =
        ViewCompat
            .getRootWindowInsets(activity.window.decorView)
            ?.getInsets(WindowInsetsCompat.Type.ime())
            ?.bottom ?: 0

    private fun isSettled(tail: List<Sample>): Boolean =
        tail.all { it.sheet != null && it.keyboardInset > 0 } &&
            tail.map { it.sheet!!.top to it.keyboardInset }.distinct().size == 1

    private fun tapScreenCentre() {
        val metrics = context.resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val y = metrics.heightPixels / 2f
        val down = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + TAP_MILLIS).forEach { (action, time) ->
            val event = MotionEvent.obtain(down, time, action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    private val deviceClock =
        object : PollClock {
            override fun now() = SystemClock.uptimeMillis()

            override fun pause() = Thread.sleep(POLL_MILLIS)
        }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
            it.bufferedReader().readText()
        }

    private companion object {
        val HIDE_ERROR_DIALOGS = Setting("global", "hide_error_dialogs")
        val SETTINGS =
            listOf(
                Setting("global", "window_animation_scale"),
                Setting("global", "transition_animation_scale"),
                Setting("global", "animator_duration_scale"),
                HIDE_ERROR_DIALOGS,
                Setting("secure", "show_ime_with_hard_keyboard"),
            )
        val HARDWARE_KEYBOARD = SETTINGS.last()

        // The longest a sheet may sit still under the keyboard: the stalled sheet of #958 sat for about half a second,
        // and a dropped frame on the emulator is far shorter.
        const val STALL_MILLIS = 150L

        // The keyboard starts about 350 ms after the sheet shows on the CI emulator, after the 300 ms slide has
        // ended, so at normal speed the two never overlap. A slower animator scale makes the slide outlast the
        // keyboard's start, as on a slow phone, which is when #958's sheet stalled.
        const val SLIDE_SCALE = 5

        // Layout and semantics bounds are whole pixels: rounding, not slack for a slow emulator. Never raise it.
        const val ROUNDING_PX = 1f

        // A stop condition for the sampling loop (the samples stopped changing), not an assertion on frame counts.
        const val SETTLE_FRAMES = 15
        const val POLL_MILLIS = 50L
        const val TIMEOUT_MILLIS = 15_000L
        const val TAP_MILLIS = 50L
        const val WARM_DOWN_MILLIS = 1_000L
        const val TRACE_FRAMES = 40
    }
}

private class Sheet(
    val top: Float,
    val bottom: Float,
)

private class Sample(
    val timeMillis: Long,
    val sheet: Sheet?,
    val keyboardInset: Int,
    val keyboardTop: Float,
)

/** One [Sample] per real frame: the dialog's keyboard inset and the sheet's bounds, in screen pixels. */
@OptIn(InternalComposeUiApi::class)
private class FrameSampler(
    private val roots: List<ViewRootForTest>,
    private val title: String,
) : Choreographer.FrameCallback {
    val samples = CopyOnWriteArrayList<Sample>()
    private val watched = mutableSetOf<ViewRootForTest>()
    private val animated = mutableMapOf<ViewRootForTest, Int>()

    @Volatile
    private var running = true

    fun stop() {
        running = false
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        samples += sample(frameTimeNanos / NANOS_PER_MILLI)
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun sample(timeMillis: Long): Sample =
        roots.firstNotNullOfOrNull { sampleRoot(it, timeMillis) } ?: Sample(timeMillis, null, 0, 0f)

    private fun sampleRoot(
        root: ViewRootForTest,
        timeMillis: Long,
    ): Sample? {
        val pane =
            if (root.view.isAttachedToWindow) findPane(root.semanticsOwner.unmergedRootSemanticsNode) else null
        val bounds = pane?.boundsInWindow
        if (bounds == null || bounds.height <= 0f) return null
        val origin = IntArray(2).also { root.view.getLocationOnScreen(it) }
        val inset = keyboardInset(root)
        return Sample(
            timeMillis,
            Sheet(origin[1] + bounds.top, origin[1] + bounds.bottom),
            inset,
            (origin[1] + root.view.rootView.height - inset).toFloat(),
        )
    }

    /**
     * The keyboard's inset as it animates: the window's root insets hold the animation's end state from its first
     * frame, so the running value comes from a [WindowInsetsAnimationCompat.Callback] on the dialog's decor view (the
     * subtree mode keeps Compose's own callback below it running).
     */
    private fun keyboardInset(root: ViewRootForTest): Int {
        if (root !in watched) {
            watched += root
            ViewCompat.setWindowInsetsAnimationCallback(
                root.view.rootView,
                object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    override fun onProgress(
                        insets: WindowInsetsCompat,
                        runningAnimations: List<WindowInsetsAnimationCompat>,
                    ): WindowInsetsCompat {
                        animated[root] = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                        return insets
                    }

                    override fun onEnd(animation: WindowInsetsAnimationCompat) {
                        if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) animated.remove(root)
                    }
                },
            )
        }
        return animated[root]
            ?: ViewCompat
                .getRootWindowInsets(root.view)
                ?.getInsets(WindowInsetsCompat.Type.ime())
                ?.bottom
            ?: 0
    }

    private fun findPane(node: SemanticsNode): SemanticsNode? =
        if (node.config.getOrNull(SemanticsProperties.PaneTitle) == title) {
            node
        } else {
            node.children.firstNotNullOfOrNull { findPane(it) }
        }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

@Composable
private fun Host(warm: Boolean) {
    var open by remember { mutableStateOf(false) }
    TallyTheme(false) {
        Box(
            Modifier.fillMaxSize().clickable { open = true },
            Alignment.Center,
        ) { Text(stringResource(R.string.open_list_add_item)) }
        if (warm) {
            val focus = remember { FocusRequester() }
            BasicTextField(rememberTextFieldState(), Modifier.focusRequester(focus))
            LaunchedEffect(Unit) {
                withFrameNanos {} // the field is attached after the first frame
                focus.requestFocus()
            }
        }
        if (open) {
            AddItemSheet(
                AddItemSheetState(
                    ItemFieldsState(ListKind.COLLECTION, ItemSheetText("", "", ""), null, false, 2076),
                    false,
                ),
                AddItemSheetActions({}, {}, {}, {}, {}, {}),
            )
        }
    }
}
