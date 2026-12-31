package app.ftbtv.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Review

private val AvatarColors = listOf(
    Color(0xFF5B6EE1), Color(0xFF2FA98C), Color(0xFFD9774B), Color(0xFFB05BD6), Color(0xFF3E9BD8), Color(0xFFC9A227), Color(0xFFD65B7A),
)

/** Reviewer avatar: the image when present, else their initial on a colour picked from the name. */
@Composable
fun ReviewAvatar(review: Review, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(AvatarColors[Math.floorMod(review.author.hashCode(), AvatarColors.size)]), contentAlignment = Alignment.Center) {
        if (review.avatar != null) {
            FtImage(TmdbSize.resize(review.avatar, TmdbSize.W185), review.author, Modifier.fillMaxSize())
        } else {
            BasicText(Format.initial(review.author), style = TextStyle(color = Color.White, fontSize = (size.value * 0.44f).sp, fontWeight = FontWeight.Bold))
        }
    }
}
