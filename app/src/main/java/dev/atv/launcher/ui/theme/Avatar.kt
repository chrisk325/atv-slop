package dev.atv.launcher.ui.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import dev.atv.launcher.data.Profile

/** Profile colours, top to bottom. A profile stores an index into this list. */
val AvatarGradients: List<List<Color>> = listOf(
    listOf(Color(0xFF6FB6FF), Color(0xFF1E6BE6)),
    listOf(Color(0xFFFF9FB2), Color(0xFFE5386D)),
    listOf(Color(0xFFFFC36B), Color(0xFFF07A13)),
    listOf(Color(0xFF8BE3A0), Color(0xFF1FA35C)),
    listOf(Color(0xFFC9A5FF), Color(0xFF7B45E0)),
    listOf(Color(0xFF7FE3E0), Color(0xFF128E9E)),
    listOf(Color(0xFFFFE07A), Color(0xFFDDA200)),
    listOf(Color(0xFFB4BAC6), Color(0xFF626A78)),
)

fun avatarGradient(color: Int): List<Color> = AvatarGradients[color.mod(AvatarGradients.size)]

/** A profile picture: the profile's colour with its initial. Fills a square [modifier]. */
@Composable
fun Avatar(profile: Profile, modifier: Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val initial = profile.name.trim().take(1).uppercase()
    Spacer(
        modifier.drawWithCache {
            val brush = Brush.verticalGradient(avatarGradient(profile.color))
            val text = measurer.measure(
                initial,
                textStyle(size.minDimension.toDp().value * 0.48f, FontWeight.SemiBold),
            )
            val at = Offset((size.width - text.size.width) / 2f, (size.height - text.size.height) / 2f)
            onDrawBehind {
                drawCircle(brush)
                drawText(text, topLeft = at)
            }
        },
    )
}
