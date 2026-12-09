package com.dong.homeworkbuddy.feature.check

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.ui.NumberPad
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme

private const val PIN_MIN = 4
private const val PIN_MAX = 6

/**
 * Asks for the parent PIN before "App đọc sai bài em" opens a graded question again.
 * - The PIN shows as dots. The check runs in the ViewModel (PinStore), never here.
 * - [message] is why the last PIN did not work, from [CheckUiState.pinMessage].
 * - A right PIN moves the flow to Confirm. The Fix screen then leaves, and this box with it.
 */
@Composable
fun ParentPinDialog(message: String?, busy: Boolean, onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Anh/chị nhập mã PIN") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    "Mở lại bước duyệt câu này khi app đọc sai bài của em.",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    if (pin.isEmpty()) "– – – –" else "•".repeat(pin.length),
                    fontSize = 40.sp,
                    letterSpacing = 8.sp,
                )
                if (message != null) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
                NumberPad(value = pin, onValueChange = { pin = it }, enabled = !busy, maxLength = PIN_MAX)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(pin)
                    pin = ""
                },
                enabled = !busy && pin.length >= PIN_MIN,
            ) { Text("Mở") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } },
    )
}

@Preview(widthDp = 1280, heightDp = 800)
@Composable
private fun ParentPinDialogPreview() {
    HomeworkBuddyTheme {
        ParentPinDialog(message = "Sai mã PIN.", busy = false, onSubmit = {}, onDismiss = {})
    }
}
