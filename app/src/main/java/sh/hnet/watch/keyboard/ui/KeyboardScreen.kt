package sh.hnet.watch.keyboard.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.CurvedLayout
import androidx.wear.compose.foundation.CurvedModifier
import androidx.wear.compose.foundation.sizeIn
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.curvedText
import kotlin.math.abs
import kotlinx.coroutines.launch
import sh.hnet.keyboard.input.Action
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.layout.Box as KeyArea
import sh.hnet.watch.keyboard.R
import sh.hnet.watch.keyboard.ime.Mode
import sh.hnet.watch.keyboard.ime.WatchController
import sh.hnet.watch.keyboard.round.Bean
import sh.hnet.watch.keyboard.round.Face
import sh.hnet.watch.keyboard.round.Pill
import sh.hnet.watch.keyboard.round.Role
import sh.hnet.watch.keyboard.round.RoundKey
import sh.hnet.watch.keyboard.round.RoundLayouts
import sh.hnet.watch.keyboard.round.SCREEN

/** The preview pill (SPEC §3.1): 136 × 30 at x 36, y 18. */
private val PREVIEW = KeyArea(36f, 18f, 172f, 48f)

/** The eye at the pill's left end, the action button at its right end (SPEC §3.1). */
private const val EYE_END = 62f
private const val ACTION_START = 142f

/**
 * The keyboard's screen (SPEC §3, §3.5, addendum 1): the preview with its label, the keys of [controller]'s panel, the hold panel, the trackpad and the gesture's trail, drawn in one canvas on the 208 dp circle; touches go to the controller, a swipe to the right from outside the keys is Back (owner's D2). [session] changes with every field, [onBack] closes the keyboard.
 */
@Composable
fun KeyboardScreen(controller: WatchController, memo: PreviewMemo, session: Int, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // The preview's text (a password's too) measured without a cache: nothing of it stays after the field closes (SPEC §2.6)
    val previewMeasurer = rememberTextMeasurer(cacheSize = 0)
    val slop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()
    // The Back swipe's offset (px): the keys follow the finger; the touches are read outside the moving layer (owner's test: read inside it, the finger "moved back" with the keys and they shook)
    val drag = remember { mutableFloatStateOf(0f) }
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(session) {
        drag.floatValue = 0f
    }

    val icons = Icons(
        shift = painterResource(R.drawable.ic_shift),
        capsLock = painterResource(R.drawable.ic_keyboard_capslock),
        delete = painterResource(R.drawable.ic_backspace),
        space = painterResource(R.drawable.ic_space_bar),
        trackpad = painterResource(R.drawable.ic_arrow_range),
        // Each size its own painter: a vector painter drawn at two sizes in one frame mixed its cached images (owner's test: a second, smaller arrow on the trackpad)
        trackpadLarge = painterResource(R.drawable.ic_arrow_range),
        spaceSmall = painterResource(R.drawable.ic_space_bar),
        dialpad = painterResource(R.drawable.ic_dialpad),
        keyboard = painterResource(R.drawable.ic_keyboard),
        eye = painterResource(R.drawable.ic_visibility),
        eyeOff = painterResource(R.drawable.ic_visibility_off),
        check = painterResource(R.drawable.ic_check),
        forward = painterResource(R.drawable.ic_arrow_forward),
        backward = painterResource(R.drawable.ic_arrow_back),
        send = painterResource(R.drawable.ic_send),
        search = painterResource(R.drawable.ic_search),
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(controller) {
                // One owner for every touch (SPEC §3.5): the preview's taps, the keys through the controller, the swipe for Back
                class Touch(val startX: Float, val startY: Float, val back: Boolean, val onPreview: Boolean) {
                    var dismissing = false
                    var moved = false
                }
                val touches = HashMap<Long, Touch>()
                try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val unit = size.width / SCREEN
                        for (change in event.changes) {
                            val id = change.id.value
                            val x = change.position.x / unit
                            val y = change.position.y / unit
                            val time = change.uptimeMillis
                            when {
                                change.pressed && !change.previousPressed -> {
                                    val onPreview = PREVIEW.contains(x, y)
                                    touches[id] = Touch(change.position.x, change.position.y, back = !controller.startsOnKeys(x, y), onPreview = onPreview)
                                    if (!onPreview) controller.down(id, x, y, time)
                                }
                                change.pressed -> {
                                    val touch = touches[id] ?: continue
                                    val dx = change.position.x - touch.startX
                                    val dy = change.position.y - touch.startY
                                    if (abs(dx) > slop || abs(dy) > slop) touch.moved = true
                                    if (!touch.dismissing && touch.back && dx > slop && abs(dx) > abs(dy)) {
                                        touch.dismissing = true
                                        controller.cancelTouches()
                                    }
                                    if (touch.dismissing) {
                                        drag.floatValue = dx.coerceAtLeast(0f)
                                    } else if (!touch.onPreview) {
                                        controller.move(id, x, y, time)
                                    }
                                }
                                else -> {
                                    val touch = touches.remove(id) ?: continue
                                    when {
                                        touch.dismissing -> scope.launch {
                                            val width = size.width.toFloat()
                                            // Past half the width: a panel or the trackpad closes first (SPEC §6, addendum 1 §5.1), else the keyboard slides out and closes
                                            val closes = drag.floatValue > width / 2f && !controller.back()
                                            animate(drag.floatValue, if (closes) width else 0f) { value, _ -> drag.floatValue = value }
                                            if (closes) back()
                                        }
                                        touch.onPreview -> if (!touch.moved) previewTap(controller, x, memo, unit)
                                        else -> controller.up(id, time)
                                    }
                                }
                            }
                            change.consume()
                        }
                    }
                }
                } finally {
                    // A touch cancelled by the system (the window went away): dropped, never typed (review)
                    if (touches.isNotEmpty()) controller.cancelTouches()
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = drag.floatValue }) {
            Canvas(Modifier.fillMaxSize()) {
                val unit = size.width / SCREEN
                val style = Styles(density.fontScale, density.density, unit)
                drawKeys(controller, colors, icons, style, measurer)
                drawPreview(controller, colors, icons, style, previewMeasurer, memo)
                drawCycle(controller, colors, icons, style, measurer)
            }
            FieldLabel(controller)
        }
    }
}

/** The curved label at the top (SPEC §3.1): the field's hint once it has text; none while a T9 key cycles (its bean takes the top, `drawCycle`). */
@Composable
private fun FieldLabel(controller: WatchController) {
    val colors = MaterialTheme.colorScheme
    val preview = controller.preview
    val hint = preview.hint
    if (controller.cycle != null || hint.isNullOrEmpty() || preview.display.isEmpty()) return
    // A fixed size, not the font scale's: about 12 characters at every scale (addendum 2 §3.1)
    val size = with(LocalDensity.current) { LABEL_SIZE.toSp() }
    CurvedLayout(Modifier.fillMaxSize(), anchor = 270f) {
        // Within the arc above the preview, ended with an ellipsis: the apps' hints are often longer (owner's test)
        curvedText(text = hint, modifier = CurvedModifier.sizeIn(maxSweepDegrees = LABEL_SWEEP), color = colors.onSurfaceVariant, fontSize = size, overflow = TextOverflow.Ellipsis)
    }
}

/** What the preview's last drawing measured: its scroll and its text's layout, for taps. Not state (the drawing keeps it); the service clears it when the field closes. */
class PreviewMemo {
    var scroll = 0f
    var layout: TextLayoutResult? = null

    fun clear() {
        scroll = 0f
        layout = null
    }
}

/** A tap on the preview at [x] (dp): the eye, the action, or the cursor at the nearest character boundary (SPEC §5). */
private fun previewTap(controller: WatchController, x: Float, memo: PreviewMemo, unit: Float) {
    val preview = controller.preview
    when {
        preview.password && x < EYE_END -> controller.toggleShown()
        x >= ACTION_START -> controller.action()
        else -> {
            val layout = memo.layout ?: return controller.tapPreview(preview.cursor)
            val textLeft = if (preview.password) EYE_END else PREVIEW.left + 12f
            controller.tapPreview(layout.getOffsetForPosition(Offset((x - textLeft) * unit + memo.scroll, layout.size.height / 2f)))
        }
    }
}

/** The painters of the keys' and the preview's icons. */
private class Icons(
    val shift: Painter,
    val capsLock: Painter,
    val delete: Painter,
    val space: Painter,
    val trackpad: Painter,
    val trackpadLarge: Painter,
    val spaceSmall: Painter,
    val dialpad: Painter,
    val keyboard: Painter,
    val eye: Painter,
    val eyeOff: Painter,
    val check: Painter,
    val forward: Painter,
    val backward: Painter,
    val send: Painter,
    val search: Painter,
)

/** Sizes on the circle: layout units (dp on this watch) to pixels, and key labels in dp that don't follow the font scale (SPEC §2.1). */
private class Styles(val fontScale: Float, val density: Float, val unit: Float) {
    /** [size] dp as a font size that ignores the font scale (key labels, SPEC §2.1). */
    fun fixed(size: Float): TextUnit = (size * unit / density / fontScale).sp

    /** [size] sp that grows with the font scale (the preview's text, SPEC §2.1). */
    fun scaled(size: Float): TextUnit = (size * unit / density).sp
}

private fun DrawScope.drawKeys(controller: WatchController, colors: androidx.wear.compose.material3.ColorScheme, icons: Icons, style: Styles, measurer: androidx.compose.ui.text.TextMeasurer) {
    val unit = style.unit
    val hold = controller.hold
    if (controller.trackpad) {
        // The trackpad's surface in place of the keys (addendum 1 §3.5)
        val area = RoundLayouts.TRACKPAD_AREA
        drawRoundRect(colors.surfaceContainerLow, Offset(area.left * unit, area.top * unit), Size(area.width * unit, area.height * unit), CornerRadius(30f * unit))
        drawRoundRect(colors.outlineVariant, Offset(area.left * unit, area.top * unit), Size(area.width * unit, area.height * unit), CornerRadius(30f * unit), style = Stroke(1f * unit))
        drawIcon(icons.trackpadLarge, area.centerX * unit, area.centerY * unit, 28f * unit, colors.outline)
    }
    for (key in controller.panel.keys) {
        val pressed = key.id in controller.pressed
        val on = (key.role == Role.SHIFT && controller.shiftMode != ShiftMode.OFF) || (key.role == Role.TRACKPAD && controller.trackpad)
        val container = when {
            on -> colors.primary
            pressed -> colors.primaryContainer
            else -> colors.surfaceContainer
        }
        val content = when {
            on -> colors.onPrimary
            pressed -> colors.onPrimaryContainer
            else -> colors.onSurface
        }
        when (val shape = key.shape) {
            is Pill -> {
                val box = shape.bounds
                val radius = minOf(box.width, box.height) / 2 * unit
                drawRoundRect(container, Offset(box.left * unit, box.top * unit), Size(box.width * unit, box.height * unit), CornerRadius(radius))
                drawFace(key, box.centerX * unit, box.centerY * unit, content, colors.onSurfaceVariant, icons, controller, style, measurer)
            }
            is Bean -> {
                val (x, y) = Bean.point(shape.radius, shape.middle)
                drawBean(shape, container, unit)
                if (key.face is Face.Label) {
                    // A label turns along the arc (SPEC §2.1), an icon stays upright
                    rotate(shape.middle - 90f, Offset(x * unit, y * unit)) {
                        drawFace(key, x * unit, y * unit, content, colors.onSurfaceVariant, icons, controller, style, measurer)
                    }
                } else {
                    drawFace(key, x * unit, y * unit, content, colors.onSurfaceVariant, icons, controller, style, measurer)
                }
            }
        }
    }
    if (hold != null) {
        // The hold panel in the letters' place (SPEC §3.5)
        val area = if (hold.words || (controller.mode == Mode.QWERTY && !controller.symbols)) RoundLayouts.QWERTY_PANEL_AREA else RoundLayouts.T9_PANEL_AREA
        drawRect(Color.Black, Offset((area.left - 4f) * unit, (area.top - 4f) * unit), Size((area.width + 8f) * unit, (area.height + 8f) * unit))
        hold.boxes.forEachIndexed { index, box ->
            val selected = index == hold.selected
            val radius = minOf(box.width, box.height) / 2 * unit
            drawRoundRect(if (selected) colors.primaryContainer else colors.surfaceContainerHigh, Offset(box.left * unit, box.top * unit), Size(box.width * unit, box.height * unit), CornerRadius(radius))
            val text = hold.cells[index].let { if (it == " ") "␣" else it }
            val textStyle = if (hold.words) TextStyle(fontSize = style.fixed(15f), fontWeight = FontWeight.Medium) else TextStyle(fontSize = style.fixed(22f))
            drawCentered(measurer, text, textStyle.copy(color = if (selected) colors.onPrimaryContainer else colors.onSurface), box.centerX * unit, box.centerY * unit, (box.width - 8f) * unit)
        }
    }
    val trail = controller.trail
    if (trail.size > 1) {
        // The gesture's trail (SPEC §3.5 `GestureTrail`): drawn only while the finger moves
        val path = Path().apply {
            moveTo(trail.first().first * unit, trail.first().second * unit)
            for ((x, y) in trail.drop(1)) lineTo(x * unit, y * unit)
        }
        drawPath(path, colors.primary, style = Stroke(4f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val (x, y) = trail.last()
        drawCircle(colors.primary, 2.5f * unit, Offset(x * unit, y * unit))
    }
}

private fun DrawScope.drawFace(
    key: RoundKey,
    x: Float,
    y: Float,
    color: Color,
    secondary: Color,
    icons: Icons,
    controller: WatchController,
    style: Styles,
    measurer: androidx.compose.ui.text.TextMeasurer,
) {
    val unit = style.unit
    when (val face = key.face) {
        is Face.Label -> {
            val textStyle = when (key.role) {
                Role.DIGIT -> TextStyle(fontSize = style.fixed(19f))
                Role.SYMBOLS, Role.LETTERS, Role.SEPARATOR, Role.PUNCTUATION -> TextStyle(fontSize = style.fixed(13f), fontWeight = FontWeight.SemiBold)
                Role.SYMBOL_GROUP -> TextStyle(fontSize = style.fixed(15f))
                Role.ZERO -> TextStyle(fontSize = style.fixed(19f))
                else -> TextStyle(fontSize = style.fixed(13f))
            }
            drawCentered(measurer, face.text, textStyle.copy(color = color), x, y, key.shape.bounds.width * unit)
        }
        is Face.Stacked -> {
            // A T9 key: the digit small on top, the letters under it (SPEC §2.1); 0 with the space's icon
            val digit = measurer.measure(face.top, TextStyle(fontSize = style.fixed(10f), color = secondary))
            if (key.role == Role.ZERO) {
                drawText(digit, topLeft = Offset(x - digit.size.width / 2f, y - digit.size.height + 1f * unit))
                drawIcon(icons.spaceSmall, x, y + 6f * unit, 14f * unit, color)
            } else {
                val letters = measurer.measure(face.bottom, TextStyle(fontSize = style.fixed(13f), fontWeight = FontWeight.Medium, color = color))
                val total = digit.size.height + letters.size.height - 4f * unit
                val top = y - total / 2
                drawText(digit, topLeft = Offset(x - digit.size.width / 2f, top))
                drawText(letters, topLeft = Offset(x - letters.size.width / 2f, top + digit.size.height - 4f * unit))
            }
        }
        Face.Icon -> {
            val painter = when (key.role) {
                Role.SHIFT -> if (controller.shiftMode == ShiftMode.LOCKED) icons.capsLock else icons.shift
                Role.DELETE -> icons.delete
                Role.SPACE -> icons.space
                Role.TRACKPAD -> icons.trackpad
                Role.SWITCH -> if (controller.switchesTo == Mode.T9) icons.dialpad else icons.keyboard
                else -> null
            }
            painter?.let { drawIcon(it, x, y, ICON * unit, color) }
        }
    }
}

/**
 * The preview (SPEC §3.1, §3.5 `Preview`): the pill, the text scrolled to keep the cursor in view, the underlined range, the cursor, the eye and the action button. Returns the text's layout, for taps; [onScroll] keeps the scroll.
 */
private fun DrawScope.drawPreview(
    controller: WatchController,
    colors: androidx.wear.compose.material3.ColorScheme,
    icons: Icons,
    style: Styles,
    measurer: androidx.compose.ui.text.TextMeasurer,
    memo: PreviewMemo,
) {
    val unit = style.unit
    val preview = controller.preview
    val pill = PREVIEW
    val topLeft = Offset(pill.left * unit, pill.top * unit)
    val pillSize = Size(pill.width * unit, pill.height * unit)
    drawRoundRect(colors.surfaceContainerLow, topLeft, pillSize, CornerRadius(pill.height / 2 * unit))
    drawRoundRect(colors.outlineVariant, topLeft, pillSize, CornerRadius(pill.height / 2 * unit), style = Stroke(1f * unit))
    if (preview.password) drawIcon(if (preview.shown) icons.eyeOff else icons.eye, (pill.left + 13f) * unit, pill.centerY * unit, 22f * unit, colors.onSurfaceVariant)
    // The action button: a 26 dp primary circle at the pill's right end
    val actionX = (pill.right - 15f) * unit
    drawCircle(colors.primary, 13f * unit, Offset(actionX, pill.centerY * unit))
    val action = when (controller.actionKind) {
        Action.GO, Action.NEXT -> icons.forward
        Action.PREVIOUS -> icons.backward
        Action.SEND -> icons.send
        Action.SEARCH -> icons.search
        else -> icons.check
    }
    drawIcon(action, actionX, pill.centerY * unit, 16f * unit, colors.onPrimary)

    val textLeft = (if (preview.password) EYE_END else pill.left + 12f) * unit
    val textRight = (ACTION_START - 2f) * unit
    val width = textRight - textLeft
    val size = if (controller.mode == Mode.NUMBER) 19f else 15f
    if (preview.display.isEmpty()) {
        val hint = preview.hint.orEmpty()
        val layout = measurer.measure(hint, TextStyle(fontSize = style.scaled(size), color = colors.onSurfaceVariant), maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = width.toInt().coerceAtLeast(1)))
        drawText(layout, topLeft = Offset(textLeft, pill.centerY * unit - layout.size.height / 2f))
        drawRect(colors.primary, Offset(textLeft, pill.centerY * unit - layout.size.height / 2.6f), Size(2f * unit, layout.size.height / 1.3f))
        memo.layout = null
        return
    }
    val layout = measurer.measure(preview.display, TextStyle(fontSize = style.scaled(size), color = colors.onSurface), maxLines = 1, softWrap = false)
    val cursorX = layout.getHorizontalPosition(preview.cursor.coerceIn(0, preview.display.length), true)
    // Keep the cursor in view: scroll only as far as it needs
    var newScroll = memo.scroll
    if (cursorX - newScroll > width - 2f * unit) newScroll = cursorX - width + 2f * unit
    if (cursorX - newScroll < 0f) newScroll = cursorX
    newScroll = newScroll.coerceIn(0f, (layout.size.width - width + 2f * unit).coerceAtLeast(0f))
    memo.scroll = newScroll
    memo.layout = layout
    val top = pill.centerY * unit - layout.size.height / 2f
    clipRect(textLeft, pill.top * unit, textRight, pill.bottom * unit) {
        translate(textLeft - newScroll, top) {
            drawText(layout)
            preview.underline?.takeIf { !it.isEmpty() }?.let { range ->
                val from = layout.getHorizontalPosition(range.first.coerceIn(0, preview.display.length), true)
                val to = layout.getHorizontalPosition((range.last + 1).coerceIn(0, preview.display.length), true)
                drawRect(colors.primary, Offset(from, layout.size.height - 3f * unit), Size(to - from, 1.5f * unit))
            }
            drawRect(colors.primary, Offset(cursorX - 1f * unit, layout.size.height * 0.12f), Size(2f * unit, layout.size.height * 0.76f))
        }
    }
}

/** A bean (SPEC §3.5 `BezelBean`): its arc with round caps within its angles; one shorter than its caps is a circle. */
private fun DrawScope.drawBean(shape: Bean, color: Color, unit: Float) {
    if (shape.arcEnd - shape.arcStart < 0.5f) {
        val (x, y) = Bean.point(shape.radius, shape.middle)
        drawCircle(color, shape.thickness / 2 * unit, Offset(x * unit, y * unit))
        return
    }
    val r = shape.radius * unit
    drawArc(
        color,
        startAngle = shape.arcStart,
        sweepAngle = shape.arcEnd - shape.arcStart,
        useCenter = false,
        topLeft = Offset(center.x - r, center.y - r),
        size = Size(2 * r, 2 * r),
        style = Stroke(shape.thickness * unit, cap = StrokeCap.Round),
    )
}

/**
 * The pending T9 character's cycle (owner, 15 Dec 2026, in place of SPEC §3.5's `CycleArc`): a bean along the top bezel, over the preview, with the characters along it, the current one on a `primary` circle (the round keys' shape: in the monochrome palette `primary` alone didn't stand out from the others). The field's label gives way meanwhile.
 */
private fun DrawScope.drawCycle(controller: WatchController, colors: androidx.wear.compose.material3.ColorScheme, icons: Icons, style: Styles, measurer: androidx.compose.ui.text.TextMeasurer) {
    val (characters, index) = controller.cycle ?: return
    val unit = style.unit
    val bean = RoundLayouts.cycleBean(characters.size)
    drawBean(bean, colors.surfaceContainer, unit)
    val step = if (characters.size > 1) (bean.arcEnd - bean.arcStart) / (characters.size - 1) else 0f
    val textStyle = TextStyle(fontSize = style.fixed(13f), fontWeight = FontWeight.SemiBold)
    characters.forEachIndexed { i, character ->
        val angle = bean.arcStart + i * step
        val (x, y) = Bean.point(bean.radius, angle)
        val at = Offset(x * unit, y * unit)
        val current = i == index
        if (current) drawCircle(colors.primary, CYCLE_CIRCLE / 2 * unit, at)
        val color = if (current) colors.onPrimary else colors.onSurface
        if (character == " ") {
            // The space as on its key (0's cycle)
            drawIcon(icons.spaceSmall, at.x, at.y, 14f * unit, color)
        } else {
            // Along the arc, as the beans' labels
            rotate(angle + 90f, at) {
                drawCentered(measurer, character, textStyle.copy(color = color), at.x, at.y, CYCLE_CIRCLE * unit)
            }
        }
    }
}

private fun DrawScope.drawCentered(measurer: androidx.compose.ui.text.TextMeasurer, text: String, style: TextStyle, x: Float, y: Float, maxWidth: Float) {
    val layout = measurer.measure(text, style, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = maxWidth.toInt().coerceAtLeast(1)))
    drawText(layout, topLeft = Offset(x - layout.size.width / 2f, y - layout.size.height / 2f))
}

private fun DrawScope.drawIcon(painter: Painter, x: Float, y: Float, size: Float, color: Color) {
    translate(x - size / 2, y - size / 2) {
        with(painter) { draw(Size(size, size), colorFilter = ColorFilter.tint(color)) }
    }
}

/** The label's arc at the top: ±25° above the preview pill (design, 15 Dec 2026). */
private const val LABEL_SWEEP = 50f

/** The label's text: 11 dp, `arcSmall`'s size at font scale 1.0, fixed (addendum 2 §3.1). */
private val LABEL_SIZE = 11.dp

/** The current character's circle in the cycle's bean: 2 dp of the bean around it. */
private const val CYCLE_CIRCLE = 18f

/** Icons on keys: 20 dp (SPEC §3.5 `BezelBean`). */
private const val ICON = 20f
