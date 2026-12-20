package com.mediax.downloader.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pattern
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mediax.downloader.domain.LockLayer
import com.mediax.downloader.domain.LockType
import com.mediax.downloader.domain.MediaLockState
import com.mediax.downloader.domain.SecurityHashHelper
import kotlinx.coroutines.delay
import kotlin.math.hypot

@Composable
fun PinLockPad(
    pinValue: String,
    isError: Boolean,
    onPinChange: (String) -> Unit,
    onConfirm: (String) -> Unit,
    modifier: Modifier = Modifier,
    minDigits: Int = 4,
    maxDigits: Int = 6
) {
    val haptic = LocalHapticFeedback.current
    val displaySlots = maxOf(minDigits, pinValue.length.coerceAtMost(maxDigits))

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // PIN indicator dots
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 12.dp)
        ) {
            repeat(maxDigits) { index ->
                val filled = index < pinValue.length
                val activeDotColor by animateColorAsState(
                    targetValue = when {
                        isError -> MaterialTheme.colorScheme.error
                        filled -> MaterialTheme.colorScheme.primary
                        index < displaySlots -> MaterialTheme.colorScheme.outline
                        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                    },
                    animationSpec = spring(),
                    label = "pin_dot_color"
                )
                Box(
                    modifier = Modifier
                        .size(if (filled) 16.dp else 13.dp)
                        .clip(CircleShape)
                        .background(
                            if (filled || isError) activeDotColor
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9")
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { digit ->
                        PinKeyButton(
                            label = digit,
                            testTag = "pin_key_$digit",
                            onClick = {
                                if (pinValue.length < maxDigits) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPinChange(pinValue + digit)
                                }
                            }
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // Backspace key
                Surface(
                    onClick = {
                        if (pinValue.isNotEmpty()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPinChange(pinValue.dropLast(1))
                        }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(60.dp)
                        .testTag("pin_key_backspace")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "Delete digit",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                PinKeyButton(
                    label = "0",
                    testTag = "pin_key_0",
                    onClick = {
                        if (pinValue.length < maxDigits) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPinChange(pinValue + "0")
                        }
                    }
                )

                // Confirm key
                val canSubmit = pinValue.length >= minDigits
                Surface(
                    onClick = {
                        if (canSubmit) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onConfirm(pinValue)
                        }
                    },
                    enabled = canSubmit,
                    shape = CircleShape,
                    color = if (canSubmit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .size(60.dp)
                        .testTag("pin_key_confirm")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Confirm PIN",
                            tint = if (canSubmit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinKeyButton(
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = Modifier
            .size(60.dp)
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun PatternLockPad(
    isError: Boolean,
    onPatternComplete: (List<Int>) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val selectedNodes = remember { mutableStateListOf<Int>() }
    var currentFinger by remember { mutableStateOf<Offset?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val lineColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val idleDotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val ringBgColor = MaterialTheme.colorScheme.surfaceVariant

    LaunchedEffect(isError) {
        if (isError) {
            delay(450)
            selectedNodes.clear()
            currentFinger = null
        }
    }

    fun nodeCenter(index: Int, size: IntSize): Offset {
        val row = index / 3
        val col = index % 3
        val cellW = size.width / 3f
        val cellH = size.height / 3f
        return Offset(col * cellW + cellW / 2f, row * cellH + cellH / 2f)
    }

    fun hitTestNode(pos: Offset, size: IntSize): Int? {
        if (size.width == 0 || size.height == 0) return null
        val threshold = (minOf(size.width, size.height) / 3f) * 0.40f
        for (i in 0..8) {
            val c = nodeCenter(i, size)
            if (hypot(pos.x - c.x, pos.y - c.y) <= threshold) return i
        }
        return null
    }

    fun midpointNode(a: Int, b: Int): Int? {
        val ar = a / 3
        val ac = a % 3
        val br = b / 3
        val bc = b % 3
        val dr = br - ar
        val dc = bc - ac
        return if ((dr % 2 == 0 && dc % 2 == 0) && (dr != 0 || dc != 0)) {
            ((ar + dr / 2) * 3) + (ac + dc / 2)
        } else null
    }

    fun registerHit(node: Int) {
        if (node in selectedNodes) return
        val last = selectedNodes.lastOrNull()
        if (last != null) {
            val mid = midpointNode(last, node)
            if (mid != null && mid !in selectedNodes) {
                selectedNodes.add(mid)
            }
        }
        selectedNodes.add(node)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .aspectRatio(1f)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                .onSizeChanged { canvasSize = it }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            selectedNodes.clear()
                            currentFinger = startOffset
                            hitTestNode(startOffset, canvasSize)?.let(::registerHit)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            currentFinger = change.position
                            hitTestNode(change.position, canvasSize)?.let(::registerHit)
                        },
                        onDragEnd = {
                            currentFinger = null
                            if (selectedNodes.isNotEmpty()) {
                                val snapshot = selectedNodes.toList()
                                onPatternComplete(snapshot)
                                if (snapshot.size < 4) {
                                    selectedNodes.clear()
                                }
                            }
                        },
                        onDragCancel = {
                            currentFinger = null
                            selectedNodes.clear()
                        }
                    )
                }
                .testTag("pattern_lock_canvas")
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val activeLine = lineColor.copy(alpha = 0.78f)
                // Connecting lines
                for (i in 0 until selectedNodes.size - 1) {
                    val start = nodeCenter(selectedNodes[i], canvasSize)
                    val end = nodeCenter(selectedNodes[i + 1], canvasSize)
                    drawLine(
                        color = activeLine,
                        start = start,
                        end = end,
                        strokeWidth = 10f,
                        cap = StrokeCap.Round
                    )
                }
                // Trailing finger line
                val lastNode = selectedNodes.lastOrNull()
                val finger = currentFinger
                if (lastNode != null && finger != null) {
                    drawLine(
                        color = activeLine.copy(alpha = 0.45f),
                        start = nodeCenter(lastNode, canvasSize),
                        end = finger,
                        strokeWidth = 8f,
                        cap = StrokeCap.Round
                    )
                }

                // 3x3 Dots
                for (i in 0..8) {
                    val center = nodeCenter(i, canvasSize)
                    val isSelected = i in selectedNodes
                    drawCircle(
                        color = if (isSelected) lineColor.copy(alpha = 0.22f) else ringBgColor.copy(alpha = 0.55f),
                        radius = if (isSelected) 34f else 22f,
                        center = center
                    )
                    if (isSelected) {
                        drawCircle(
                            color = lineColor,
                            radius = 34f,
                            center = center,
                            style = Stroke(width = 4f)
                        )
                    }
                    drawCircle(
                        color = if (isSelected) lineColor else idleDotColor,
                        radius = if (isSelected) 12f else 9f,
                        center = center
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        TextButton(
            onClick = {
                selectedNodes.clear()
                currentFinger = null
            }
        ) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Clear Pattern")
        }
    }
}

@Composable
fun LockSetupDialog(
    layer: LockLayer,
    initialType: LockType = LockType.PIN,
    onDismiss: () -> Unit,
    onSave: (LockType, String) -> Unit
) {
    var selectedType by remember {
        mutableStateOf(if (initialType == LockType.PATTERN) LockType.PATTERN else LockType.PIN)
    }
    var step by remember { mutableStateOf(1) } // 1 = create, 2 = confirm
    var firstSecret by remember { mutableStateOf("") }
    var currentPin by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun resetFlow(newType: LockType = selectedType) {
        selectedType = newType
        step = 1
        firstSecret = ""
        currentPin = ""
        errorMsg = null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 16.dp)
                .testTag("lock_setup_dialog"),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = if (layer == LockLayer.HIDDEN_VAULT) Icons.Rounded.EnhancedEncryption else Icons.Rounded.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (layer == LockLayer.HIDDEN_VAULT) "Set Hidden Vault Lock (Layer 2)" else "Set Media Lock",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = when {
                        step == 1 && selectedType == LockType.PIN -> "Enter a 4 to 6 digit PIN"
                        step == 2 && selectedType == LockType.PIN -> "Re-enter the same PIN to confirm"
                        step == 1 -> "Draw a pattern connecting at least 4 dots"
                        else -> "Draw the same pattern again to confirm"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = selectedType == LockType.PIN,
                        onClick = { resetFlow(LockType.PIN) },
                        label = { Text("Simple PIN") },
                        leadingIcon = { Icon(Icons.Rounded.Pin, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("choose_pin_lock_chip")
                    )
                    FilterChip(
                        selected = selectedType == LockType.PATTERN,
                        onClick = { resetFlow(LockType.PATTERN) },
                        label = { Text("Pattern Lock") },
                        leadingIcon = { Icon(Icons.Rounded.Pattern, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("choose_pattern_lock_chip")
                    )
                }

                errorMsg?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (selectedType == LockType.PIN) {
                    PinLockPad(
                        pinValue = currentPin,
                        isError = errorMsg != null,
                        onPinChange = {
                            currentPin = it
                            errorMsg = null
                        },
                        onConfirm = { entered ->
                            if (!SecurityHashHelper.isValidPin(entered)) {
                                errorMsg = "PIN must be 4 to 6 digits."
                            } else if (step == 1) {
                                firstSecret = entered
                                currentPin = ""
                                step = 2
                            } else if (entered == firstSecret) {
                                onSave(LockType.PIN, entered)
                            } else {
                                errorMsg = "PINs did not match. Try again."
                                currentPin = ""
                                step = 1
                                firstSecret = ""
                            }
                        }
                    )
                } else {
                    PatternLockPad(
                        isError = errorMsg != null,
                        onPatternComplete = { nodes ->
                            if (!SecurityHashHelper.isValidPattern(nodes)) {
                                errorMsg = "Connect at least 4 dots."
                            } else {
                                val encoded = SecurityHashHelper.encodePattern(nodes)
                                if (step == 1) {
                                    firstSecret = encoded
                                    step = 2
                                    errorMsg = null
                                } else if (encoded == firstSecret) {
                                    onSave(LockType.PATTERN, encoded)
                                } else {
                                    errorMsg = "Patterns did not match. Start again."
                                    firstSecret = ""
                                    step = 1
                                }
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
fun LockVerificationDialog(
    title: String,
    subtitle: String,
    lockType: LockType,
    isLayerTwo: Boolean = false,
    onVerify: (String, (Boolean, String?) -> Unit) -> Unit,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit
) {
    var pinValue by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isErrorFlash by remember { mutableStateOf(false) }

    LaunchedEffect(isErrorFlash) {
        if (isErrorFlash) {
            delay(500)
            isErrorFlash = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 16.dp)
                .testTag("lock_verification_dialog"),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                1.5.dp,
                if (isLayerTwo) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
                else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            )
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = if (isLayerTwo) Icons.Rounded.EnhancedEncryption else Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = if (isLayerTwo) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                errorMsg?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (lockType == LockType.PIN) {
                    PinLockPad(
                        pinValue = pinValue,
                        isError = isErrorFlash,
                        onPinChange = {
                            pinValue = it
                            errorMsg = null
                        },
                        onConfirm = { entered ->
                            onVerify(entered) { ok, err ->
                                if (ok) {
                                    onSuccess()
                                } else {
                                    pinValue = ""
                                    errorMsg = err ?: "Wrong PIN."
                                    isErrorFlash = true
                                }
                            }
                        }
                    )
                } else {
                    PatternLockPad(
                        isError = isErrorFlash,
                        onPatternComplete = { nodes ->
                            if (!SecurityHashHelper.isValidPattern(nodes)) {
                                errorMsg = "Connect at least 4 dots."
                                isErrorFlash = true
                            } else {
                                onVerify(SecurityHashHelper.encodePattern(nodes)) { ok, err ->
                                    if (ok) {
                                        onSuccess()
                                    } else {
                                        errorMsg = err ?: "Wrong pattern."
                                        isErrorFlash = true
                                    }
                                }
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
fun LockSettingsDialog(
    lockState: MediaLockState,
    hiddenCount: Int,
    lockedCount: Int,
    onSetupLayer: (LockLayer, LockType) -> Unit,
    onDisablePrimaryLock: () -> Unit,
    onDisableHiddenSecondLock: () -> Unit,
    onLockVaultNow: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Double-Layer Media Lock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Layer 1 Card
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Layer 1 • Locked Media",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (lockState.isPrimaryEnabled) {
                                "Active: ${lockState.primaryLockType.label} ($lockedCount locked)"
                            } else {
                                "Lock is Off. Set a Simple PIN or Pattern Lock to protect media."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { onSetupLayer(LockLayer.PRIMARY, LockType.PIN) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_set_primary_pin")
                            ) {
                                Icon(Icons.Rounded.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("PIN")
                            }
                            FilledTonalButton(
                                onClick = { onSetupLayer(LockLayer.PRIMARY, LockType.PATTERN) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_set_primary_pattern")
                            ) {
                                Icon(Icons.Rounded.Pattern, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Pattern")
                            }
                        }
                        if (lockState.isPrimaryEnabled) {
                            OutlinedButton(
                                onClick = onDisablePrimaryLock,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_turn_off_lock")
                            ) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Turn Off Lock System")
                            }
                        }
                    }
                }

                // Layer 2 Card (only active once Layer 1 is configured)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Layer 2 • Hidden Vault (Inside Locked)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                !lockState.isPrimaryEnabled -> "Enable Layer 1 lock first to hide media inside the double-locked vault."
                                lockState.hasSeparateHiddenLock -> "Separate ${lockState.hiddenLockType.label} active ($hiddenCount hidden)."
                                else -> "Currently re-verifies Layer 1 code ($hiddenCount hidden). Set a separate code for stronger double security."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (lockState.isPrimaryEnabled) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onSetupLayer(LockLayer.HIDDEN_VAULT, LockType.PIN) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_set_hidden_pin")
                                ) {
                                    Text("2nd PIN")
                                }
                                Button(
                                    onClick = { onSetupLayer(LockLayer.HIDDEN_VAULT, LockType.PATTERN) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_set_hidden_pattern")
                                ) {
                                    Text("2nd Pattern")
                                }
                            }
                            if (lockState.hasSeparateHiddenLock) {
                                TextButton(
                                    onClick = onDisableHiddenSecondLock,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Use Layer 1 Code Instead")
                                }
                            }
                        }
                    }
                }

                if (lockState.isPrimaryEnabled && (lockState.isPrimaryUnlocked || lockState.isHiddenUnlocked)) {
                    HorizontalDivider()
                    OutlinedButton(
                        onClick = onLockVaultNow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Lock Vault Now")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}
