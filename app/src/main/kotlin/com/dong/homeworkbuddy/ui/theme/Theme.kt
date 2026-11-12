package com.dong.homeworkbuddy.ui.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Device spec for @Preview: the Galaxy Tab S10 FE in landscape (2304 × 1440 px at 280 dpi). */
const val TABLET_PREVIEW = "spec:width=1316dp,height=823dp,dpi=280"

// Bright and friendly colors for children. Light only: dark mode is out of scope for v1.
private val Blue = Color(0xFF2563EB)
private val BlueContainer = Color(0xFFDCE7FF)
private val OnBlueContainer = Color(0xFF0B2A6B)
private val Amber = Color(0xFFF59E0B)
private val AmberContainer = Color(0xFFFFEBC2)
private val OnAmberContainer = Color(0xFF4A2C00)
private val Green = Color(0xFF16A34A)
private val GreenContainer = Color(0xFFD5F5DF)
private val OnGreenContainer = Color(0xFF0A3D1D)
private val Red = Color(0xFFDC2626)
private val RedContainer = Color(0xFFFFE1E1)
private val OnRedContainer = Color(0xFF5C0B0B)
private val Cream = Color(0xFFFFF9F0)
private val Ink = Color(0xFF1F2430)
private val InkSoft = Color(0xFF4B5263)

private val KidColors = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = BlueContainer,
    onPrimaryContainer = OnBlueContainer,
    secondary = Amber,
    onSecondary = OnAmberContainer,
    secondaryContainer = AmberContainer,
    onSecondaryContainer = OnAmberContainer,
    // Tertiary is the "correct" color (green).
    tertiary = Green,
    onTertiary = Color.White,
    tertiaryContainer = GreenContainer,
    onTertiaryContainer = OnGreenContainer,
    error = Red,
    onError = Color.White,
    errorContainer = RedContainer,
    onErrorContainer = OnRedContainer,
    background = Cream,
    onBackground = Ink,
    surface = Cream,
    onSurface = Ink,
    surfaceVariant = Color(0xFFF1ECE3),
    onSurfaceVariant = InkSoft,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFDF8),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFFBF5EA),
    surfaceContainerHighest = Color(0xFFF5EEE2),
    outline = Color(0xFFB9B2A6),
    outlineVariant = Color(0xFFE2DBCF),
)

private fun style(size: Int, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size * 13 / 10) =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, fontWeight = weight)

// Big text: children read it on a tablet held at arm's length. Body is at least 22 sp, buttons 26 sp.
private val KidTypography = Typography(
    displayLarge = style(72, FontWeight.Bold),
    displayMedium = style(56, FontWeight.Bold),
    displaySmall = style(46, FontWeight.Bold),
    headlineLarge = style(42, FontWeight.SemiBold),
    headlineMedium = style(36, FontWeight.SemiBold),
    headlineSmall = style(30, FontWeight.SemiBold),
    titleLarge = style(30, FontWeight.SemiBold),
    titleMedium = style(26, FontWeight.Medium),
    titleSmall = style(24, FontWeight.Medium),
    bodyLarge = style(28),
    bodyMedium = style(24),
    bodySmall = style(22),
    labelLarge = style(26, FontWeight.SemiBold),
    labelMedium = style(24, FontWeight.Medium),
    labelSmall = style(22, FontWeight.Medium),
)

private val KidShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

@Composable
fun HomeworkBuddyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = KidColors, typography = KidTypography, shapes = KidShapes, content = content)
}

/** Sizes shared by all screens. Material 3 buttons are 40 dp tall, too small for children. */
object KidSize {
    val ButtonHeight = 80.dp
    val SmallButtonHeight = 72.dp
    val IconButton = 72.dp
    val ScreenPadding = 32.dp
}

enum class KidButtonStyle {
    /** The main action (blue). */
    Primary,

    /** "Yes, this is right" (green). */
    Positive,

    /** "Not right" or a second choice (amber). Not red: red feels like a punishment to a child. */
    Secondary,

    /** A quiet action with a border. */
    Outlined,

    /** A small action without a border, for example "Gọi anh/chị". Still 72 dp tall to tap easily. */
    Text,
}

/** A big button for children: at least 72 dp tall, 26 sp text, an optional icon. */
@Composable
fun KidButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: KidButtonStyle = KidButtonStyle.Primary,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val height = if (style == KidButtonStyle.Text) KidSize.SmallButtonHeight else KidSize.ButtonHeight
    val sized = modifier.heightIn(min = height)
    val padding = PaddingValues(horizontal = 32.dp, vertical = 12.dp)
    val content: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
    val colors = MaterialTheme.colorScheme
    when (style) {
        KidButtonStyle.Primary -> Button(onClick, sized, enabled, contentPadding = padding) { content() }

        KidButtonStyle.Positive -> Button(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = colors.tertiary, contentColor = colors.onTertiary),
            contentPadding = padding,
        ) { content() }

        KidButtonStyle.Secondary -> Button(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.secondaryContainer,
                contentColor = colors.onSecondaryContainer,
            ),
            contentPadding = padding,
        ) { content() }

        KidButtonStyle.Outlined -> OutlinedButton(onClick, sized, enabled, contentPadding = padding) { content() }

        KidButtonStyle.Text -> TextButton(onClick, sized, enabled, contentPadding = padding) { content() }
    }
}
