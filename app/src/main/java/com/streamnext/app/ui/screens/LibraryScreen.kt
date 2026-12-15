package com.streamnext.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.WatchHistoryItem
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.viewmodel.UiState

enum class LibrarySubTab(val label: String) {
    BOOKMARKS("Marcadores"),
    HISTORY("Historial")
}

@Composable
fun LibraryScreen(
    selectedTab: LibrarySubTab,
    onSelectTab: (LibrarySubTab) -> Unit,
    bookmarksState: UiState<List<ContentBookmark>>,
    historyState: UiState<List<WatchHistoryItem>>,
    isGoogleAccount: Boolean,
    onOpenBookmark: (ContentBookmark) -> Unit,
    onAddBookmarkClick: () -> Unit,
    onEditBookmarkClick: (ContentBookmark) -> Unit,
    onToggleFavorite: (ContentBookmark) -> Unit,
    onToggleWatched: (ContentBookmark) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onOpenHistoryItem: (WatchHistoryItem) -> Unit,
    onDeleteHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSwitchToGoogleSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LibrarySubTab.entries.forEach { tab ->
                val isSelected = selectedTab == tab
                Surface(
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(tab) }
                        .tvFocusRing(shape = RoundedCornerShape(12.dp))
                        .testTag(
                            if (tab == LibrarySubTab.BOOKMARKS) "library_tab_bookmarks" else "library_tab_history"
                        )
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        Icon(
                            imageVector = if (tab == LibrarySubTab.BOOKMARKS) Icons.Rounded.Bookmarks else Icons.Rounded.History,
                            contentDescription = null,
                            tint = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            when (selectedTab) {
                LibrarySubTab.BOOKMARKS -> BookmarksScreen(
                    bookmarksState = bookmarksState,
                    onOpenBookmark = onOpenBookmark,
                    onAddBookmarkClick = onAddBookmarkClick,
                    onEditBookmarkClick = onEditBookmarkClick,
                    onToggleFavorite = onToggleFavorite,
                    onToggleWatched = onToggleWatched,
                    onDeleteBookmark = onDeleteBookmark,
                    modifier = Modifier.fillMaxSize()
                )
                LibrarySubTab.HISTORY -> HistoryScreen(
                    historyState = historyState,
                    isGoogleAccount = isGoogleAccount,
                    onOpenHistoryItem = onOpenHistoryItem,
                    onDeleteHistoryItem = onDeleteHistoryItem,
                    onClearHistory = onClearHistory,
                    onSwitchToGoogleSignIn = onSwitchToGoogleSignIn,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
