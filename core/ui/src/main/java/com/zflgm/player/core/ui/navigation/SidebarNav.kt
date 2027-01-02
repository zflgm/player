package com.zflgm.player.core.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zflgm.player.core.model.NavButtonSize
import com.zflgm.player.core.ui.components.tvFocusRing

/**
 * Visual metrics for the sidebar (navigation rail) buttons. Shared by the real rail and the live
 * preview card in Appearance settings so both always stay in sync.
 */
@Immutable
data class SidebarNavMetrics(
    val railWidth: Dp,
    val railHorizontalPadding: Dp,
    val itemHeight: Dp,
    val itemHorizontalPadding: Dp,
    val iconSize: Dp,
    val iconTextGap: Dp,
    val labelSize: TextUnit,
    val cornerRadius: Dp,
    val itemSpacing: Dp,
)

fun NavButtonSize.sidebarNavMetrics(): SidebarNavMetrics = when (this) {
    NavButtonSize.STANDARD -> SidebarNavMetrics(
        railWidth = 224.dp,
        railHorizontalPadding = 12.dp,
        itemHeight = 44.dp,
        itemHorizontalPadding = 12.dp,
        iconSize = 20.dp,
        iconTextGap = 12.dp,
        labelSize = 14.sp,
        cornerRadius = 12.dp,
        itemSpacing = 5.dp,
    )

    NavButtonSize.LARGE -> SidebarNavMetrics(
        railWidth = 264.dp,
        railHorizontalPadding = 14.dp,
        itemHeight = 64.dp,
        itemHorizontalPadding = 16.dp,
        iconSize = 28.dp,
        iconTextGap = 14.dp,
        labelSize = 18.sp,
        cornerRadius = 16.dp,
        itemSpacing = 6.dp,
    )

    NavButtonSize.EXTRA_LARGE -> SidebarNavMetrics(
        railWidth = 288.dp,
        railHorizontalPadding = 16.dp,
        itemHeight = 78.dp,
        itemHorizontalPadding = 18.dp,
        iconSize = 34.dp,
        iconTextGap = 16.dp,
        labelSize = 21.sp,
        cornerRadius = 18.dp,
        itemSpacing = 8.dp,
    )
}

/**
 * One sidebar navigation button sized by [metrics].
 *
 * When [onClick] is null the item is rendered as a static preview (used by the Appearance screen),
 * with the same visuals but without click handling or focus decoration.
 */
@Composable
fun SidebarNavigationItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    metrics: SidebarNavMetrics,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(metrics.cornerRadius)
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val iconColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        contentColor
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        Color.Transparent
    }

    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = metrics.itemHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.iconTextGap),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconColor,
                modifier = Modifier.size(metrics.iconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = metrics.labelSize,
                    lineHeight = metrics.labelSize * 1.3f,
                ),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (onClick != null) {
        Surface(
            selected = selected,
            onClick = onClick,
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            modifier = modifier
                .fillMaxWidth()
                .height(metrics.itemHeight)
                .tvFocusRing(shape = shape)
                .semantics { role = Role.Tab },
            content = content,
        )
    } else {
        Surface(
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            modifier = modifier
                .fillMaxWidth()
                .height(metrics.itemHeight),
            content = content,
        )
    }
}
