package com.dong.homeworkbuddy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme

enum class NumberPadMode {
    /** 0–9 and ⌫. Each tap adds a digit at the end. */
    DIGITS,

    /** The signs > < = and ⌫, for COMPARE questions. A tap replaces the sign. */
    COMPARE,
}

/**
 * A big keypad for children. It has no text field: the screen shows [value] where it fits best,
 * for example in the blank of "27 + 18 = __".
 */
@Composable
fun NumberPad(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    mode: NumberPadMode = NumberPadMode.DIGITS,
    enabled: Boolean = true,
    maxLength: Int = 9,
) {
    val backspace = { onValueChange(value.dropLast(1)) }
    Column(modifier.width(PAD_WIDTH), verticalArrangement = Arrangement.spacedBy(GAP)) {
        when (mode) {
            NumberPadMode.DIGITS -> {
                val type = { digit: String -> if (value.length < maxLength) onValueChange(value + digit) }
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9")).forEach { row ->
                    PadRow { row.forEach { PadKey(it, enabled, onClick = { type(it) }) } }
                }
                PadRow {
                    PadKey("0", enabled, weight = 2f, onClick = { type("0") })
                    BackspaceKey(enabled, onClick = backspace)
                }
            }

            NumberPadMode.COMPARE -> {
                PadRow { listOf(">", "<", "=").forEach { PadKey(it, enabled, onClick = { onValueChange(it) }) } }
                PadRow {
                    Box(Modifier.weight(2f))
                    BackspaceKey(enabled, onClick = backspace)
                }
            }
        }
    }
}

private val PAD_WIDTH = 360.dp
private val KEY_HEIGHT = 88.dp
private val GAP = 12.dp

@Composable
private fun PadRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP), content = content)
}

@Composable
private fun RowScope.PadKey(label: String, enabled: Boolean, weight: Float = 1f, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.weight(weight).height(KEY_HEIGHT),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 2.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 44.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RowScope.BackspaceKey(enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.weight(1f).height(KEY_HEIGHT),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 2.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Xóa", modifier = Modifier.size(44.dp))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NumberPadPreview() {
    HomeworkBuddyTheme {
        var value by remember { mutableStateOf("35") }
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            NumberPad(value = value, onValueChange = { value = it })
            NumberPad(value = ">", onValueChange = {}, mode = NumberPadMode.COMPARE)
        }
    }
}
