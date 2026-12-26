package com.darkkaiser.jeonnamculturemap.ui.detail

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.SportsBasketball
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.ui.theme.LocalIsDarkTheme

val StoreCategory.icon: ImageVector
    get() = when (this) {
        StoreCategory.CULTURE_ARTS -> Icons.Outlined.TheaterComedy
        StoreCategory.BOOK_STATIONERY -> Icons.Outlined.AutoStories
        StoreCategory.ACADEMY_EDU -> Icons.Outlined.School
        StoreCategory.SPORTS_FITNESS -> Icons.Outlined.FitnessCenter
        StoreCategory.HOBBY_GOODS -> Icons.Outlined.SportsBasketball
        StoreCategory.ACCOMMODATION -> Icons.Outlined.Hotel
        StoreCategory.TOUR_LEISURE -> Icons.Outlined.Landscape
        StoreCategory.OTHER -> Icons.Outlined.Category
    }

@Composable
fun CategoryBadge(
    category: StoreCategory,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val fg = Color(if (isDark) category.darkColorArgb else category.colorArgb)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = fg.copy(alpha = if (isDark) 0.20f else 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = category.icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = category.displayName,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun CardSupportBadge(
    store: Store,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val fg = when {
        store.supportGwangju && store.supportNh -> Color(if (isDark) 0xFF6EE7B7 else 0xFF047857)
        store.supportGwangju -> Color(if (isDark) 0xFF93C5FD else 0xFF1D4ED8)
        store.supportNh -> Color(if (isDark) 0xFFFCD34D else 0xFFB45309)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = fg.copy(alpha = if (isDark) 0.20f else 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.CreditCard,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = store.cardBadgeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
