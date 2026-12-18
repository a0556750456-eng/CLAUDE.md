package com.manul.lock

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private enum class AnalogTimeStep { HOUR, MINUTE }

@Composable
internal fun AnalogTimePickerDialog(
    initialTime: String,
    hebrew: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val parsed = remember(initialTime) {
        runCatching {
            val parts = initialTime.split(":")
            parts[0].toInt() to parts[1].toInt()
        }.getOrDefault(8 to 0)
    }
    var hour by remember(initialTime) { mutableStateOf(parsed.first.coerceIn(0, 23)) }
    var minute by remember(initialTime) { mutableStateOf(parsed.second.coerceIn(0, 59)) }
    var minuteSelected by remember(initialTime) { mutableStateOf(false) }
    var step by remember(initialTime) { mutableStateOf(AnalogTimeStep.HOUR) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (step) {
                    AnalogTimeStep.HOUR -> if (hebrew) "בחירת שעה" else "Select hour"
                    AnalogTimeStep.MINUTE -> if (hebrew) "בחירת דקות" else "Select minutes"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val clockPrimary = MaterialTheme.colorScheme.primary
                val clockOutline = MaterialTheme.colorScheme.outline
                val clockOnSurface = MaterialTheme.colorScheme.onSurface
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Text("%02d:%02d".format(hour, minute), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                }
                Canvas(
                    Modifier.size(280.dp)
                        .pointerInput(step) {
                            detectTapGestures { position ->
                                if (step == AnalogTimeStep.HOUR) {
                                    hour = selectedHour(position, size.width.toFloat(), size.height.toFloat())
                                    step = AnalogTimeStep.MINUTE
                                } else {
                                    minute = selectedMinute(position, size.width.toFloat(), size.height.toFloat())
                                    minuteSelected = true
                                    // Automatic flow: hour -> minutes -> confirm,
                                    // no extra Confirm tap needed.
                                    onConfirm("%02d:%02d".format(hour, minute))
                                }
                            }
                        }
                        .pointerInput(step) {
                            detectDragGestures(
                                onDragEnd = {
                                    if (step == AnalogTimeStep.HOUR) {
                                        step = AnalogTimeStep.MINUTE
                                    } else if (minuteSelected) {
                                        onConfirm("%02d:%02d".format(hour, minute))
                                    }
                                },
                            ) { change, _ ->
                                change.consume()
                                if (step == AnalogTimeStep.HOUR) {
                                    hour = selectedHour(change.position, size.width.toFloat(), size.height.toFloat())
                                } else {
                                    minute = selectedMinute(change.position, size.width.toFloat(), size.height.toFloat())
                                    minuteSelected = true
                                }
                            }
                        },
                ) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = size.minDimension * 0.46f
                    val primary = clockPrimary
                    val outline = clockOutline
                    val onSurface = clockOnSurface
                    drawCircle(outline, radius = radius, center = center, style = Stroke(width = 1.5.dp.toPx()))
                    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textAlign = Paint.Align.CENTER
                        textSize = 13.sp.toPx()
                        color = onSurface.toArgb()
                    }
                    val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textAlign = Paint.Align.CENTER
                        textSize = 13.sp.toPx()
                        color = primary.toArgb()
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    val native = drawContext.canvas.nativeCanvas
                    if (step == AnalogTimeStep.HOUR) {
                        for (index in 0 until 12) {
                            val angle = (index * 30.0 - 90.0) * PI / 180.0
                            val outerHour = if (index == 0) 12 else index
                            val innerHour = if (index == 0) 0 else index + 12
                            val outerX = center.x + cos(angle).toFloat() * radius * 0.82f
                            val outerY = center.y + sin(angle).toFloat() * radius * 0.82f
                            val innerX = center.x + cos(angle).toFloat() * radius * 0.52f
                            val innerY = center.y + sin(angle).toFloat() * radius * 0.52f
                            native.drawText(outerHour.toString(), outerX, outerY + labelPaint.textSize / 3f, if (hour == outerHour) selectedPaint else labelPaint)
                            native.drawText(innerHour.toString(), innerX, innerY + labelPaint.textSize / 3f, if (hour == innerHour) selectedPaint else labelPaint)
                        }
                        val inner = hour == 0 || hour > 12
                        val index = if (hour == 0) 0 else if (hour > 12) hour - 12 else hour % 12
                        val angle = (index * 30.0 - 90.0) * PI / 180.0
                        val selectorRadius = radius * if (inner) 0.52f else 0.82f
                        val selected = Offset(center.x + cos(angle).toFloat() * selectorRadius, center.y + sin(angle).toFloat() * selectorRadius)
                        drawLine(primary, center, selected, strokeWidth = 2.dp.toPx())
                        drawCircle(primary, radius = 18.dp.toPx(), center = selected)
                    } else {
                        for (index in 0 until 60 step 5) {
                            val angle = (index * 6.0 - 90.0) * PI / 180.0
                            val x = center.x + cos(angle).toFloat() * radius * 0.82f
                            val y = center.y + sin(angle).toFloat() * radius * 0.82f
                            val paint = if (minute == index) selectedPaint else labelPaint
                            native.drawText("%02d".format(index), x, y + paint.textSize / 3f, paint)
                        }
                        val angle = (minute * 6.0 - 90.0) * PI / 180.0
                        val selected = Offset(center.x + cos(angle).toFloat() * radius * 0.82f, center.y + sin(angle).toFloat() * radius * 0.82f)
                        drawLine(primary, center, selected, strokeWidth = 2.dp.toPx())
                        drawCircle(primary, radius = 18.dp.toPx(), center = selected)
                    }
                    drawCircle(primary, radius = 4.dp.toPx(), center = center)
                }
                Text(
                    if (step == AnalogTimeStep.HOUR) {
                        if (hebrew) "בחר שעה בלוח; הטבעת הפנימית מציגה 13–23 ו־00." else "Choose an hour; the inner ring shows 13–23 and 00."
                    } else {
                        if (hebrew) "בחר דקות בלוח. אפשר לגעת או לגרור." else "Choose minutes. Tap or drag on the clock."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            if (step == AnalogTimeStep.MINUTE) {
                Row {
                    TextButton(onClick = {
                        minuteSelected = false
                        step = AnalogTimeStep.HOUR
                    }) {
                        Text(if (hebrew) "חזרה לשעה" else "Back to hour")
                    }
                    TextButton(
                        enabled = minuteSelected,
                        onClick = { onConfirm("%02d:%02d".format(hour, minute)) },
                    ) {
                        Text(if (hebrew) "אישור" else "Confirm")
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (hebrew) "ביטול" else "Cancel") } },
    )
}

internal fun selectedHour(position: Offset, width: Float, height: Float): Int {
    val dx = position.x - width / 2f
    val dy = position.y - height / 2f
    val degrees = (atan2(dy, dx) * 180.0 / PI + 90.0 + 360.0) % 360.0
    val index = degrees.div(30.0).roundToInt() % 12
    val radius = sqrt(dx * dx + dy * dy)
    val inner = radius < minOf(width, height) * 0.46f * 0.67f
    return if (inner) {
        if (index == 0) 0 else index + 12
    } else {
        if (index == 0) 12 else index
    }
}

internal fun selectedMinute(position: Offset, width: Float, height: Float): Int {
    val degrees = (atan2(position.y - height / 2f, position.x - width / 2f) * 180.0 / PI + 90.0 + 360.0) % 360.0
    return (degrees.div(6.0).roundToInt() % 60)
}
