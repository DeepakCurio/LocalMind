package dev.localmind.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.localmind.ui.theme.LM

/**
 * The spacing rhythm. Every gap in the app is one of these, so vertical rhythm
 * is a decision made once instead of a 7dp here and an 11dp there.
 */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 28.dp
}

private val CardShape = RoundedCornerShape(16.dp)
private val ControlShape = RoundedCornerShape(12.dp)

/** How much a card wants to be noticed. */
enum class Emphasis { Flat, Raised, Accent }

/**
 * One card surface. Radius 16 for cards, 12 for controls: two radii, used
 * consistently, so the shape language reads as deliberate.
 */
@Composable
fun LMCard(
    modifier: Modifier = Modifier,
    emphasis: Emphasis = Emphasis.Raised,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = LM.colors
    val background = when (emphasis) {
        Emphasis.Flat -> colors.surface
        Emphasis.Raised -> colors.surface2
        Emphasis.Accent -> colors.signalSoft
    }
    val border = when (emphasis) {
        Emphasis.Accent -> colors.signalLine
        else -> colors.line
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(background, CardShape)
            .border(1.dp, border, CardShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(Space.l),
    ) {
        content()
    }
}

/**
 * The uppercase micro-heading above a group. One per group, never decorative:
 * it is the only thing that separates "CATALOG" from "INSTALLED" at a glance.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = Space.xl, bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text.uppercase(),
            style = LM.type.label,
            color = LM.colors.text3,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(trailing, style = LM.type.caption, color = LM.colors.text3)
        }
    }
}

/** Screen header: icon, title, one line of context. */
@Composable
fun ScreenTitle(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Space.xl, vertical = Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(LM.colors.surface2),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = LM.colors.signal, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(Space.m))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = LM.type.title, color = LM.colors.text)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = LM.type.caption,
                    color = LM.colors.text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.s))
            trailing()
        }
    }
}

/** A dot plus a label: the only way state is shown. No badges, no bouncing. */
@Composable
fun StatePill(text: String, tone: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(LM.colors.surface2)
            .border(1.dp, LM.colors.line, CircleShape)
            .padding(horizontal = Space.s + 2.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tone))
        Spacer(Modifier.width(6.dp))
        Text(text, style = LM.type.caption, color = LM.colors.text2, maxLines = 1)
    }
}

/** Primary action. One per screen region, filled with the signal colour. */
@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ButtonSurface(
        text = text,
        modifier = modifier,
        enabled = enabled,
        fill = if (enabled) LM.colors.signal else LM.colors.surface2,
        label = if (enabled) LM.colors.canvas else LM.colors.text3,
        border = null,
        onClick = onClick,
    )
}

/** Secondary action. Outline only, so it never competes with the primary. */
@Composable
fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ButtonSurface(
        text = text,
        modifier = modifier,
        enabled = enabled,
        fill = Color.Transparent,
        label = if (enabled) LM.colors.text else LM.colors.text3,
        border = LM.colors.line2,
        onClick = onClick,
    )
}

/** Destructive action: outline that turns into the danger colour when pressed. */
@Composable
fun DangerButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ButtonSurface(
        text = text,
        modifier = modifier,
        enabled = enabled,
        fill = LM.colors.dangerSoft,
        label = LM.colors.danger,
        border = null,
        onClick = onClick,
    )
}

@Composable
private fun ButtonSurface(
    text: String,
    modifier: Modifier,
    enabled: Boolean,
    fill: Color,
    label: Color,
    border: Color?,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val alpha by animateFloatAsState(if (pressed) 0.82f else 1f, label = "button-press")
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(ControlShape)
            .background(fill.copy(alpha = if (enabled) alpha else 0.6f), ControlShape)
            .then(if (border != null) Modifier.border(1.dp, border, ControlShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = Space.l, vertical = Space.m),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = LM.type.button, color = label, maxLines = 1)
    }
}

/** A 44dp square icon button, for inline actions that are not the main action. */
@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tone: Color = LM.colors.text2,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(ControlShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tone, modifier = Modifier.size(20.dp))
    }
}

/**
 * Empty and error states get an icon, a short title and at most one action.
 * A wall of grey text is what an empty screen looked like before.
 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    icon: ImageVector? = null,
    tone: Color = LM.colors.text3,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.xl, vertical = Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LM.colors.surface2),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(Space.m))
        }
        Text(title, style = LM.type.heading, color = LM.colors.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(Space.xs))
        Text(
            body,
            style = LM.type.body,
            color = LM.colors.text2,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Space.l))
            PrimaryButton(actionLabel, onClick = onAction)
        }
    }
}

/** Label left, value right. The value is the point, so it gets the metric style. */
@Composable
fun MetaRow(label: String, value: String, tone: Color? = null, mono: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = LM.type.body, color = LM.colors.text2, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Space.m))
        Text(
            value,
            style = if (mono) LM.type.metric else LM.type.body,
            color = tone ?: LM.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A fact with a status dot, used where colour alone would carry the meaning. */
@Composable
fun StatusRow(label: String, value: String, tone: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(tone))
        Spacer(Modifier.width(Space.s))
        Text(label, style = LM.type.body, color = LM.colors.text2, modifier = Modifier.weight(1f))
        Text(value, style = LM.type.metric, color = LM.colors.text, maxLines = 1)
    }
}

@Composable
fun Divider(inset: Boolean = false) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = if (inset) Space.xl else 0.dp)
            .height(1.dp)
            .background(LM.colors.hairline),
    )
}

/** A small on/off switch that reads as a row, not a Material switch. */
@Composable
fun ToggleRow(
    label: String,
    description: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ControlShape)
            .toggleable(value = checked, onValueChange = onChange)
            .padding(vertical = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = LM.type.body, color = LM.colors.text)
            if (description != null) {
                Text(description, style = LM.type.caption, color = LM.colors.text3)
            }
        }
        Spacer(Modifier.width(Space.m))
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 26.dp)
                .clip(CircleShape)
                .background(if (checked) LM.colors.signal else LM.colors.surface3)
                .border(1.dp, if (checked) LM.colors.signal else LM.colors.line2, CircleShape),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (checked) LM.colors.canvas else LM.colors.text3),
            )
        }
    }
}
