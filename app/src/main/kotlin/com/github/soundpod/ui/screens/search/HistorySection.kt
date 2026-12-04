package com.github.soundpod.ui.screens.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.core.ui.ColorPalette
import com.github.soundpod.R
import com.github.soundpod.models.SearchQuery
import com.github.soundpod.ui.screens.settings.SettingsColumn
import com.github.soundpod.ui.screens.settings.SettingsGroup

@Composable
fun HistorySection(
    history: List<SearchQuery>,
    onHistoryClick: (String) -> Unit,
    onDeleteClick: (SearchQuery) -> Unit,
    onClearAllClick: () -> Unit,
    colorPalette: ColorPalette,
    playerPadding: Dp
) {

    Column(
        modifier = Modifier
            .padding(PaddingValues(bottom = playerPadding))
    ){
        SettingsGroup(
            title = stringResource(R.string.search_history),
        ){
            LazyColumn {
                items(history) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onHistoryClick(item.query) }
                            .padding(horizontal = 22.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.query,
                            style = typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                            color = colorPalette.text
                        )
                        IconButton(
                            onClick = { onDeleteClick(item) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Outlined.Clear, stringResource(id = R.string.delete), tint = colorPalette.text)
                        }
                    }
                }
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        HorizontalDivider(
                            modifier = Modifier.fillMaxWidth(0.88f),
                        )
                    }
                    SettingsColumn(
                        title = stringResource(id = R.string.clear),
                        titleAlignment = TextAlign.Center,
                        onClick = onClearAllClick,
                    )
                }
            }
        }
    }
}