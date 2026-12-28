package dev.atv.launcher.ui.overlay

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.R
import dev.atv.launcher.data.Sound
import dev.atv.launcher.data.Sounds
import dev.atv.launcher.graph
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.panelGlass
import dev.atv.launcher.ui.glass.rimBrush
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.lerp
import dev.atv.launcher.ui.theme.textStyle

/** An alert with one action and Cancel. The harmless choice has focus first. */
class ConfirmOverlay(
    val title: String,
    val message: String,
    val confirm: String,
    val destructive: Boolean = false,
    val onConfirm: () -> Unit,
) : Overlay() {
    private var button by mutableIntStateOf(if (destructive) CANCEL else CONFIRM)
    private var pressed by mutableStateOf(false)
    private var sounds: Sounds? = null

    override fun onMove(dir: Dir, repeat: Boolean) {
        val next = when (dir) {
            Dir.Left -> CONFIRM
            Dir.Right -> CANCEL
            else -> button
        }
        if (next != button) {
            pressed = false
            button = next
            sounds?.play(Sound.Move)
        } else if (!repeat) sounds?.play(Sound.Edge)
    }

    override fun onSelectDown() {
        pressed = true
    }

    override fun onSelectCancel() {
        pressed = false
    }

    override fun onSelect() {
        pressed = false
        sounds?.play(Sound.Select)
        close()
        if (button == CONFIRM) onConfirm()
    }

    override fun onBack() {
        sounds?.play(Sound.Back)
        close()
    }

    @Composable
    override fun Content(backdrop: Backdrop?) {
        val graph = LocalContext.current.graph
        SideEffect { sounds = graph.sounds }
        Alert(this, backdrop, Alignment.Center) {
            Label(title, 38f, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 3)
            if (message.isNotEmpty()) {
                Label(
                    message, 27f, Modifier.padding(top = 14.dp),
                    color = LocalPalette.current.secondary, align = TextAlign.Center, maxLines = 6,
                )
            }
            Row(Modifier.padding(top = 40.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                GlassButton(
                    confirm, button == CONFIRM, pressed,
                    onFocus = { button = CONFIRM }, onClick = ::onSelect,
                    modifier = Modifier.weight(1f), destructive = destructive,
                )
                GlassButton(
                    stringResource(R.string.cancel), button == CANCEL, pressed,
                    onFocus = { button = CANCEL }, onClick = ::onSelect,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    private companion object {
        const val CONFIRM = 0
        const val CANCEL = 1
    }
}

/** Asks for a short text with the TV's own keyboard, which needs real focus and raw keys. */
class TextPromptOverlay(
    val title: String,
    val initial: String,
    val onDone: (String) -> Unit,
) : Overlay() {
    override val rawKeys get() = !closing

    private val text = TextFieldState(initial)
    private var sounds: Sounds? = null

    private fun finish() {
        if (closing) return
        sounds?.play(Sound.Select)
        close()
        onDone(text.text.toString())
    }

    override fun onBack() {
        sounds?.play(Sound.Back)
        close()
    }

    @Composable
    override fun Content(backdrop: Backdrop?) {
        val graph = LocalContext.current.graph
        SideEffect { sounds = graph.sounds }
        val keyboard = LocalSoftwareKeyboardController.current
        val field = remember { FocusRequester() }
        val done = remember { FocusRequester() }
        val cancel = remember { FocusRequester() }
        LaunchedEffect(closing) {
            if (closing) {
                keyboard?.hide()
            } else {
                field.requestFocus()
                keyboard?.show()
            }
        }

        fun go(to: FocusRequester): Boolean {
            sounds?.play(Sound.Move)
            return to.requestFocus()
        }

        // The keyboard takes the lower half of the screen.
        Alert(this, backdrop, Alignment.TopCenter, Modifier.padding(top = 96.dp)) {
            Label(title, 38f, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 2)
            Field(
                Modifier.padding(top = 32.dp).focusRequester(field).onPreviewKeyEvent { event ->
                    when (event.key) {
                        Key.DirectionDown -> !event.pressed || go(done)
                        Key.DirectionUp -> true
                        // An Enter from a real keyboard finishes; the remote's OK brings the keyboard back.
                        Key.DirectionCenter -> true.also { if (event.pressed) keyboard?.show() }
                        else -> false
                    }
                },
            )
            Row(Modifier.padding(top = 32.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                FocusButton(
                    stringResource(R.string.done), done, ::finish, Modifier.weight(1f),
                    up = { go(field) }, right = { go(cancel) },
                )
                FocusButton(
                    stringResource(R.string.cancel), cancel, ::onBack, Modifier.weight(1f),
                    up = { go(field) }, left = { go(done) },
                )
            }
        }
    }

    @Composable
    private fun Field(modifier: Modifier) {
        val palette = LocalPalette.current
        var focused by remember { mutableStateOf(false) }
        val focus = highlight(focused)
        BasicTextField(
            state = text,
            modifier = modifier.fillMaxWidth().height(88.dp).onFocusChanged { focused = it.isFocused },
            textStyle = textStyle(38f, color = palette.text),
            cursorBrush = SolidColor(palette.text),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { finish() },
            decorator = { inner ->
                Box(
                    Modifier.fillMaxSize()
                        .drawBehind {
                            val f = focus.value.coerceIn(0f, 1f)
                            drawRoundRect(palette.text, cornerRadius = CornerRadius(size.height / 2), alpha = 0.08f + 0.10f * f)
                        }
                        .border(1.5f.dp, rimBrush(), CircleShape)
                        .padding(horizontal = 36.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { inner() }
            },
        )
    }
}

private val KeyEvent.pressed get() = type == KeyEventType.KeyDown

/** A [GlassButton] in the Compose focus system. */
@Composable
private fun FocusButton(
    label: String,
    requester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier,
    up: () -> Boolean,
    left: () -> Boolean = { true },
    right: () -> Boolean = { true },
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    GlassButton(
        label, focused, pressed,
        onFocus = { requester.requestFocus() }, onClick = onClick,
        modifier = modifier
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                pressed = false
            }
            .onKeyEvent { event ->
                when (event.key) {
                    Key.DirectionUp -> !event.pressed || up()
                    Key.DirectionLeft -> !event.pressed || left()
                    Key.DirectionRight -> !event.pressed || right()
                    Key.DirectionDown -> true
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA -> true.also {
                        if (event.pressed) pressed = true
                        else if (pressed) onClick()
                    }
                    else -> false
                }
            }
            .focusable(),
    )
}

/** Dims the screen and springs a centred glass panel into view. */
@Composable
private fun Alert(
    overlay: Overlay,
    backdrop: Backdrop?,
    alignment: Alignment,
    modifier: Modifier = Modifier,
    width: Dp = 720.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val presence = overlay.presence
    val reduceMotion = LocalContext.current.graph.settings.reduceMotion
    Box(
        Modifier.fillMaxSize()
            .drawBehind { drawRect(Color.Black, alpha = 0.5f * presence.value.coerceIn(0f, 1f)) }
            .pointerInput(Unit) { detectTapGestures { overlay.close() } },
        contentAlignment = alignment,
    ) {
        Column(
            modifier
                .graphicsLayer {
                    val p = presence.value
                    val scale = if (reduceMotion) 1f else lerp(0.86f, 1f, p)
                    scaleX = scale
                    scaleY = scale
                    alpha = (p * 1.4f).coerceIn(0f, 1f)
                }
                .width(width)
                .pointerInput(Unit) { detectTapGestures {} }
                .panelGlass(backdrop, 52.dp, shadow = false)
                .padding(48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}
