package com.github.soundpod.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun TextFieldDialog(
    title: String,
    hintText: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
    modifier: Modifier = Modifier,
    cancelText: String = stringResource(id = R.string.cancel),
    doneText: String = stringResource(id = R.string.done),
    initialTextInput: String = "",
    singleLine: Boolean = true,
    maxLines: Int = 1,
    onCancel: () -> Unit = onDismiss,
    isTextInputValid: (String) -> Boolean = { it.isNotEmpty() }
) {
    val focusRequester = remember { FocusRequester() }
    val textFieldState = rememberTextFieldState(
        initialText = initialTextInput,
        initialSelection = TextRange(0, initialTextInput.length)
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(6.dp)
            ) {
                Column(
                    modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
                ) {
                    // Title
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 20.sp
                        ),
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    BasicTextField(
                        state = textFieldState,
                        lineLimits = if (singleLine) {
                            TextFieldLineLimits.SingleLine
                        } else {
                            TextFieldLineLimits.MultiLine(maxHeightInLines = maxLines)
                        },
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 16.sp
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (singleLine) ImeAction.Done else ImeAction.None
                        ),
                        onKeyboardAction = KeyboardActionHandler {
                            val currentText = textFieldState.text.toString()
                            if (isTextInputValid(currentText)) {
                                onDismiss()
                                onDone(currentText)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .focusRequester(focusRequester),
                        decorator = { innerTextField ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (textFieldState.text.isEmpty()) {
                                        Text(
                                            text = hintText,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                            fontSize = 16.sp
                                        )
                                    }
                                    innerTextField()
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // Buttons
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = cancelText,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxHeight(0.5f)
                                .width(1.dp)
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f))
                        )

                        TextButton(
                            onClick = {
                                val currentText = textFieldState.text.toString()
                                if (isTextInputValid(currentText)) {
                                    onDismiss()
                                    onDone(currentText)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = doneText,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(100.milliseconds)
        focusRequester.requestFocus()
        textFieldState.edit {
            selection = TextRange(0, length)
        }
    }
}
@Composable
fun ConfirmationDialog(
    title: String,
    text: String? = null,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    cancelText: String = stringResource(id = R.string.cancel),
    confirmText: String = stringResource(id = R.string.confirm),
    onCancel: () -> Unit = onDismiss
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                }
            ) {
                Text(text = confirmText)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel
            ) {
                Text(text = cancelText)
            }
        },
        title = {
            Text(text = title)
        },
        text = {
            text?.let {
                Text(text = it)
            }
        }
    )
}

@Composable
inline fun <T> ValueSelectorDialog(
    noinline onDismiss: () -> Unit,
    title: String,
    selectedValue: T,
    values: List<T>,
    crossinline onValueSelected: (T) -> Unit,
    crossinline valueText: (T) -> String = { it.toString() }
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.cancel))
            }
        },
        title = {
            Text(text = title)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                values.forEach { value ->
                    ListItem(
                        modifier = Modifier.clickable(
                            onClick = {
                                onDismiss()
                                onValueSelected(value)
                            }
                        ),
                        leadingContent = {
                            RadioButton(
                                selected = selectedValue == value,
                                onClick = {
                                    onDismiss()
                                    onValueSelected(value)
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(
                            containerColor = AlertDialogDefaults.containerColor
                        )
                    ) {
                        Text(text = valueText(value))
                    }
                }
            }
        }
    )
}


@Composable
inline fun <T> ThemeSelectorDialog(
    title: String,
    selectedValue: T,
    values: List<T>,
    noinline onDismiss: () -> Unit,
    crossinline onValueSelected: (T) -> Unit,
    crossinline valueText: @Composable (T) -> String = { it.toString() }
) {
    var tempSelected by remember { mutableStateOf(selectedValue) }

    val haptic = LocalHapticFeedback.current
    val colorPalette = LocalAppearance.current.colorPalette
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .padding(horizontal = 24.dp, 18.dp)
                )

                Column(
                    modifier = Modifier
                        .padding(vertical = 3.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    values.forEach { value ->

                        val interactionSource = remember { MutableInteractionSource() }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }
                                ) {
                                    tempSelected = value
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                                    val press = PressInteraction.Press(Offset.Zero)
                                    interactionSource.tryEmit(press)
                                    interactionSource.tryEmit(PressInteraction.Release(press))
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = tempSelected == value,
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = colorPalette.accent,
                                    unselectedColor = colorPalette.text.copy(alpha = 0.6f)
                                ),
                                onClick = {
                                    tempSelected = value
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                                    val press = PressInteraction.Press(Offset.Zero)
                                    interactionSource.tryEmit(press)
                                    interactionSource.tryEmit(PressInteraction.Release(press))
                                },
                                interactionSource = interactionSource
                            )

                            Spacer(Modifier.width(16.dp))

                            Text(
                                text = valueText(value),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel))
                    }
                    TextButton(
                        onClick = {
                            onValueSelected(tempSelected)
                            onDismiss()
                        }
                    ) {
                        Text(stringResource(R.string.ok))
                    }
                }
            }
        }
    }
}

@Composable
inline fun <T> MultiSelectorDialog(
    title: String,
    selectedValues: Set<T>,
    values: List<T>,
    noinline onDismiss: () -> Unit,
    crossinline onConfirm: (Set<T>) -> Unit,
    crossinline valueText: @Composable (T) -> String = { it.toString() }
) {
    var tempSelected by remember { mutableStateOf(selectedValues) }

    val haptic = LocalHapticFeedback.current
    val colorPalette = LocalAppearance.current.colorPalette
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .padding(horizontal = 24.dp, 18.dp)
                )

                Column(
                    modifier = Modifier
                        .padding(vertical = 3.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    values.forEach { value ->

                        val interactionSource = remember { MutableInteractionSource() }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }
                                ) {
                                    tempSelected = if (tempSelected.contains(value)) {
                                        tempSelected - value
                                    } else {
                                        tempSelected + value
                                    }
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                                    val press = PressInteraction.Press(Offset.Zero)
                                    interactionSource.tryEmit(press)
                                    interactionSource.tryEmit(PressInteraction.Release(press))
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = tempSelected.contains(value),
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colorPalette.accent,
                                    uncheckedColor = colorPalette.text.copy(alpha = 0.6f),
                                    checkmarkColor = colorPalette.onAccent
                                ),
                                onCheckedChange = { checked ->
                                    tempSelected = if (checked) {
                                        tempSelected + value
                                    } else {
                                        tempSelected - value
                                    }
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                                    val press = PressInteraction.Press(Offset.Zero)
                                    interactionSource.tryEmit(press)
                                    interactionSource.tryEmit(PressInteraction.Release(press))
                                },
                                interactionSource = interactionSource
                            )

                            Spacer(Modifier.width(16.dp))

                            Text(
                                text = valueText(value),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel))
                    }
                    TextButton(
                        onClick = {
                            onConfirm(tempSelected)
                            onDismiss()
                        }
                    ) {
                        Text(stringResource(R.string.ok))
                    }
                }
            }
        }
    }
}
