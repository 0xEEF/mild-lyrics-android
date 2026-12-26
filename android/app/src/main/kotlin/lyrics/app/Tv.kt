@file:Suppress("DEPRECATION_ERROR")
// The deprecated Indication path is the one that fits: a ring worn by every
// clickable at once, drawn from an interaction the composition already sees.
// The IndicationNodeFactory it points at wants a Modifier.Node of its own,
// which is more machinery than a border needs.

package lyrics.app

import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationInstance
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as StrokeStyle
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Whether the screen this runs on is a TV's: no touchscreen to drive the app
 * by, and a D-pad instead. A TV says so itself (its `uiMode`); a box or an
 * emulator that does not is judged by the one feature it has not got.
 */
@Composable
fun isTv(): Boolean {
    val conf = LocalConfiguration.current
    val uiMode = conf.uiMode
    val ctx = LocalContext.current
    // The setting lives in the viewer's prefs, not in composition: reading it
    // here is what makes the switch in Settings take effect everywhere isTv()
    // is asked, so it goes into the memo's keys.
    val tvMode = remember(ctx) { lyrics.viewer.Settings(ctx) }.tvMode
    // The option is a landscape switch, not a device one: a phone turned it on
    // is in TV mode while it is held wide, and back to the touch view when it
    // is held up. A TV device is in TV mode either way.
    val landscape = conf.screenWidthDp > conf.screenHeightDp
    // The feature check goes to the package manager: once per mode, not once
    // per button that asks.
    return remember(uiMode, ctx, tvMode, landscape) {
        val tvDevice = (uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            !ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
        tvDevice || (tvMode && landscape)
    }
}

/**
 * Where the remote has landed: a ring around whatever holds the focus, in
 * white with a margin of air between it and the element, so the selection
 * surrounds the element instead of sitting on its edge. The rounding follows
 * the element's own -- [TvRingCircle] is the same ring for the buttons the
 * design draws round. Provided as the whole app's [androidx.compose.foundation.LocalIndication]
 * on a TV, so every clickable wears it without being told -- a remote has no
 * finger of its own to say where a press would be.
 */
object TvRing : Indication {
    @Suppress("OVERRIDE_DEPRECATION")
    @Composable
    override fun rememberUpdatedInstance(interactionSource: InteractionSource): IndicationInstance =
        ringInstance(interactionSource, false)
}

/** The same ring as a true circle, for [RoundIcon] and its like. */
object TvRingCircle : Indication {
    @Suppress("OVERRIDE_DEPRECATION")
    @Composable
    override fun rememberUpdatedInstance(interactionSource: InteractionSource): IndicationInstance =
        ringInstance(interactionSource, true)
}

@Composable
private fun ringInstance(interactionSource: InteractionSource, circle: Boolean): IndicationInstance {
    val focused = remember(interactionSource) { mutableStateOf(false) }
    LaunchedEffect(interactionSource) {
        // Only the focus interactions move the ring: a Click or Release in
        // the middle of holding focus must not un-light it, or pressing OK
        // on a row would take its ring away while it still holds focus.
        interactionSource.interactions.collect {
            focused.value = when (it) {
                is FocusInteraction.Focus -> true
                is FocusInteraction.Unfocus -> false
                else -> focused.value
            }
        }
    }
    return remember(interactionSource, focused, circle) { RingInstance(focused, circle) }
}

private class RingInstance(private val focused: State<Boolean>,
                           private val circle: Boolean) : IndicationInstance {
    override fun ContentDrawScope.drawIndication() {
        drawContent()
        if (!focused.value) return
        val w = 2.5.dp.toPx()
        // The ring stands OFF the element by a margin of air -- outside its
        // bounds, so words that fill their box never cross it -- and follows
        // the element's own rounding out by the same margin.
        val g = 4.dp.toPx()
        val r = if (circle) size.minDimension / 2f + g
                else min(size.minDimension / 2f, 14.dp.toPx()) + g
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(-g, -g),
            size = Size(size.width + 2 * g, size.height + 2 * g),
            cornerRadius = CornerRadius(r.coerceAtLeast(0f)),
            style = StrokeStyle(w),
        )
    }
}

/**
 * Focus for a control that is not clickable -- a scrub bar, a slider, a drag
 * handle: the remote can land on it, the ring says it has, and [onKey] gives
 * the D-pad's keys somewhere to go. What [onKey] leaves unconsumed bubbles on
 * to the focus search beneath, as anywhere else.
 */
@Composable
fun Modifier.tvFocusable(onKey: (KeyEvent) -> Boolean): Modifier {
    val source = remember { MutableInteractionSource() }
    return focusable(true, source)
        .indication(source, TvRing)
        .onKeyEvent { if (it.type != KeyEventType.KeyUp) onKey(it) else false }
}

/**
 * On a TV a text field must not hold the remote. Left and right still move
 * the cursor inside it, but up and down step out of it -- to the row above
 * or below, the keyboard closing as the focus goes -- so the page carries
 * on instead of the field swallowing every press. The preview phase runs
 * before the field's own cursor keys see the press, which is what makes
 * stepping out possible at all; while a keyboard is up it takes the arrows
 * first, as a TV keyboard should, and the field lets go on the press after
 * the keyboard is dismissed.
 */
@Composable
fun Modifier.tvFieldKeys(): Modifier {
    if (!isTv()) return this
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    return onPreviewKeyEvent { ev ->
        when (ev.key) {
            Key.DirectionUp, Key.DirectionDown -> {
                if (ev.type == KeyEventType.KeyDown) {
                    ime?.hide()
                    val dir = if (ev.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up
                    if (!focus.moveFocus(dir)) focus.clearFocus()
                }
                true
            }
            else -> false
        }
    }
}

/**
 * The companion to [tvFieldKeys] for the back key: while a field on a TV
 * holds the focus, Back lets go of the field (and its keyboard) first, and
 * only the press after that leaves the page -- the same two stages the
 * keyboard's own back gives a phone. [held] is the field's focus state.
 */
@Composable
fun TvFieldBack(held: Boolean) {
    if (!isTv() || !held) return
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    androidx.activity.compose.BackHandler { focus.clearFocus(); ime?.hide() }
}