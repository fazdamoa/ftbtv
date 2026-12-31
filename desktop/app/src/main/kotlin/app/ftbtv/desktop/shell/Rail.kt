package app.ftbtv.desktop.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.User
import app.ftbtv.core.ui.components.FtGlyph
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.desktop.components.FtTooltip
import app.ftbtv.desktop.components.focusRing
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.rememberHoverFocus
import app.ftbtv.desktop.components.rememberSource

/** Windows at least this wide get the labelled sidebar; narrower ones the compact icon rail. */
val ExpandedRailBreakpoint: Dp = 1440.dp
val ExpandedRailWidth: Dp = 228.dp
val CompactRailWidth: Dp = 88.dp

/**
 * Left navigation: logo at the top, the sections, Settings and the signed-in user at the bottom. [expanded] = wide
 * sidebar with labels beside the icons (like other media apps); otherwise a compact rail with small labels below.
 */
@Composable
fun NavRail(selected: Section?, onSection: (Section) -> Unit, user: User?, expanded: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxHeight()) {
        Column(
            Modifier.width(if (expanded) ExpandedRailWidth else CompactRailWidth).fillMaxHeight().background(FtColors.Surface)
                .padding(vertical = FtSpacing.xl, horizontal = if (expanded) FtSpacing.l else FtSpacing.s + 2.dp)
                .testTag("rail"),
            horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (expanded) FtSpacing.xs else FtSpacing.s),
        ) {
            if (expanded) FtLogo(30.dp, Modifier.padding(start = FtSpacing.m, bottom = FtSpacing.xl))
            else FtGlyph(34.dp, Modifier.padding(bottom = FtSpacing.l))
            Section.entries.filter { !it.bottom }.forEach { s -> RailItem(s, s == selected, expanded) { onSection(s) } }
            Spacer(Modifier.weight(1f))
            Section.entries.filter { it.bottom }.forEach { s -> RailItem(s, s == selected, expanded) { onSection(s) } }
            if (user != null) {
                Spacer(Modifier.height(FtSpacing.s))
                UserChip(user, expanded) { onSection(Section.Settings) }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.05f)))
    }
}

@Composable
private fun RailItem(section: Section, selected: Boolean, expanded: Boolean, onClick: () -> Unit) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val tint by animateColorAsState(
        when {
            selected && !expanded -> FtColors.OnAccent
            selected -> FtColors.Accent
            hf.active -> FtColors.TextPrimary
            else -> FtColors.TextSecondary
        },
        tween(120),
    )
    val shape = RoundedCornerShape(10.dp)
    val itemModifier = Modifier.testTag("rail.${section.name}").semantics { this.selected = selected }
    if (expanded) {
        val bg by animateColorAsState(
            when {
                selected -> FtColors.Accent.copy(alpha = 0.14f)
                hf.active -> Color.White.copy(alpha = 0.06f)
                else -> Color.Transparent
            },
            tween(120),
        )
        Row(
            itemModifier.fillMaxWidth().height(44.dp).clip(shape).background(bg).focusRing(hf.focused, shape)
                .ftClickable(source, role = Role.Tab, onClick = onClick).padding(horizontal = FtSpacing.m),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FtSpacing.m + 2.dp),
        ) {
            Icon(section.icon, null, Modifier.size(22.dp), tint = tint)
            Text(
                section.label,
                style = FtType.bodyStrong.copy(fontSize = 15.sp, color = if (selected) FtColors.TextPrimary else tint, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            )
            if (selected) {
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(6.dp).clip(CircleShape).background(FtColors.Accent))
            }
        }
    } else {
        Column(
            itemModifier.width(72.dp).clip(shape).focusRing(hf.focused, shape)
                .ftClickable(source, role = Role.Tab, onClick = onClick).padding(vertical = FtSpacing.xs + 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FtSpacing.xs),
        ) {
            val pill by animateColorAsState(
                when {
                    selected -> FtColors.Accent
                    hf.active -> Color.White.copy(alpha = 0.10f)
                    else -> Color.Transparent
                },
                tween(120),
            )
            Box(Modifier.width(52.dp).height(32.dp).clip(CircleShape).background(pill), contentAlignment = Alignment.Center) {
                Icon(section.icon, null, Modifier.size(22.dp), tint = tint)
            }
            Text(
                section.label,
                style = FtType.label.copy(fontSize = 11.5.sp, color = if (selected) FtColors.TextPrimary else if (hf.active) FtColors.TextPrimary else FtColors.TextSecondary),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun UserChip(user: User, expanded: Boolean, onClick: () -> Unit) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val shape = RoundedCornerShape(12.dp)
    FtTooltip(if (expanded) null else "Signed in as ${user.username}") {
        Row(
            Modifier.testTag("rail.user").then(if (expanded) Modifier.fillMaxWidth() else Modifier).clip(shape)
                .background(if (hf.active) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                .focusRing(hf.focused, shape)
                .ftClickable(source, onClickLabel = "Account settings", onClick = onClick)
                .padding(FtSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(FtColors.AccentDim), contentAlignment = Alignment.Center) {
                Text(Format.initial(user.username), style = FtType.bodyStrong.copy(color = FtColors.OnAccent, fontWeight = FontWeight.Black, fontSize = 16.sp))
            }
            if (expanded) {
                Column(Modifier.weight(1f)) {
                    Text(user.username, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (user.isAdmin) "Admin" else "Signed in", style = FtType.caption)
                }
            }
        }
    }
}
