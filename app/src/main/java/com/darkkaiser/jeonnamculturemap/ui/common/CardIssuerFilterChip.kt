package com.darkkaiser.jeonnamculturemap.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter

@Composable
fun CardIssuerFilterChip(
    selectedIssuer: CardIssuerFilter,
    onSelectIssuer: (CardIssuerFilter) -> Unit,
    modifier: Modifier = Modifier,
    colors: SelectableChipColors = FilterChipDefaults.filterChipColors(),
    elevation: SelectableChipElevation? = FilterChipDefaults.filterChipElevation(),
    border: BorderStroke? = FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = selectedIssuer != CardIssuerFilter.ALL,
    ),
    onBeforeOpenMenu: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val isFiltered = selectedIssuer != CardIssuerFilter.ALL
    val chipLabel = if (isFiltered) selectedIssuer.shortLabel else selectedIssuer.label

    Box(modifier = modifier) {
        FilterChip(
            selected = isFiltered,
            onClick = {
                onBeforeOpenMenu?.invoke()
                expanded = true
            },
            colors = colors,
            elevation = elevation,
            border = border,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.CreditCard,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
            },
            label = { Text(chipLabel) },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            CardIssuerFilter.entries.forEach { issuer ->
                val isSelected = selectedIssuer == issuer
                DropdownMenuItem(
                    text = {
                        Text(
                            text = issuer.label,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "선택됨",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelectIssuer(issuer)
                    },
                )
            }
        }
    }
}
