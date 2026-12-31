package app.ftbtv.feature.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.feature.tv.focus.tryFocus

/**
 * D-pad friendly text field. Raw text fields trap D-pad focus on TV (left/right move the cursor, the IME covers
 * the screen), so this is a focusable "button" that shows the value; Select opens the on-screen keyboard for an inner
 * field, and the keyboard's action (or Up/Down) returns to D-pad navigation.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    leadingIcon: ImageVector? = null,
    error: String? = null,
    /** Red outline without text below, for screens that show the error themselves. */
    highlightError: Boolean = error != null,
    textStyle: TextStyle = TvType.bodyStrong,
    /** Start editing (keyboard up) as soon as the field is focused, e.g. the search box. */
    editOnFocus: Boolean = false,
) {
    var editing by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    // Own the cursor: a plain String field starts with it at 0, so a prefilled value couldn't be deleted with the remote.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    val inner = remember { FocusRequester() }
    val outer = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(editing) {
        if (editing) {
            field = field.copy(selection = TextRange(field.text.length))
            inner.tryFocus()
            keyboard?.show()
        }
    }
    fun stopEditing(move: FocusDirection? = null) {
        keyboard?.hide()
        editing = false
        if (move != null) focusManager.moveFocus(move) else outer.requestFocus()
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        if (label.isNotEmpty()) Text(label, style = TvType.label.copy(color = FtColors.TextSecondary))
        Surface(
            onClick = { editing = true },
            modifier = Modifier.fillMaxWidth().focusRequester(outer)
                .onFocusChanged {
                    focused = it.hasFocus
                    if (it.isFocused && editOnFocus) editing = true
                },
            shape = ClickableSurfaceDefaults.shape(FtShapes.cardLarge),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = FtColors.SurfaceRaised,
                focusedContainerColor = FtColors.SurfaceHighlight,
                pressedContainerColor = FtColors.SurfaceHighlight,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, if (highlightError) FtColors.Error else FtColors.Outline), shape = FtShapes.cardLarge),
                focusedBorder = Border(BorderStroke(2.dp, FtColors.Accent), shape = FtShapes.cardLarge),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.m),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
            ) {
                if (leadingIcon != null) Icon(leadingIcon, null, Modifier.size(22.dp), tint = if (focused) FtColors.Accent else FtColors.TextSecondary)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty() && !editing) Text(placeholder, style = textStyle.copy(color = FtColors.TextSecondary, fontWeight = FontWeight.Normal), maxLines = 1)
                    BasicTextField(
                        value = field,
                        onValueChange = { v ->
                            val changed = v.text != field.text
                            field = v
                            if (changed) onValueChange(v.text)
                        },
                        singleLine = true,
                        textStyle = textStyle,
                        cursorBrush = SolidColor(FtColors.Accent),
                        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType, imeAction = imeAction, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onAny = { stopEditing(); onImeAction() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(inner)
                            .focusProperties { canFocus = editing }
                            .onFocusChanged { if (!it.isFocused && editing) editing = false }
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (e.key) {
                                    Key.DirectionDown -> { stopEditing(FocusDirection.Down); true }
                                    Key.DirectionUp -> { stopEditing(FocusDirection.Up); true }
                                    Key.Back -> { stopEditing(); true }
                                    else -> false
                                }
                            },
                    )
                }
            }
        }
        if (error != null) Text(error, style = TvType.body.copy(color = FtColors.Error))
    }
}
