package com.antigravity.remote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.remote.ui.theme.CodeTextStyle
import com.antigravity.remote.ui.theme.DiffAddBgDark
import com.antigravity.remote.ui.theme.DiffAddBgLight
import com.antigravity.remote.ui.theme.DiffAddTextDark
import com.antigravity.remote.ui.theme.DiffAddTextLight
import com.antigravity.remote.ui.theme.DiffDelBgDark
import com.antigravity.remote.ui.theme.DiffDelBgLight
import com.antigravity.remote.ui.theme.DiffDelTextDark
import com.antigravity.remote.ui.theme.DiffDelTextLight
import com.antigravity.remote.ui.theme.DiffHunkBgDark
import com.antigravity.remote.ui.theme.DiffHunkBgLight
import com.antigravity.remote.ui.theme.DiffHunkText
import com.antigravity.remote.ui.theme.DiffHunkTextDark
import com.antigravity.remote.ui.theme.LocalPlayfulPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffViewerSheet(
    filePath: String,
    diffContent: String,
    isDarkTheme: Boolean = isSystemInDarkTheme(),
    onDismiss: () -> Unit
) {
    val palette = LocalPlayfulPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val lines = diffContent.lines()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "文件差异对比",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = filePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                PlayfulIconBadgeButton(onClick = onDismiss, size = 36.dp) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            if (diffContent.isBlank()) {
                Text(
                    text = "暂无可展示的文本差异（可能是空文件或二进制文件）。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                val hScroll = rememberScrollState()
                val shape = RoundedCornerShape(16.dp)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(460.dp)
                        .padding(horizontal = 14.dp)
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(1.5.dp, palette.inkBorder), shape)
                        .horizontalScroll(hScroll)
                ) {
                    items(lines) { line ->
                        val (bg, fg) = when {
                            line.startsWith("+++") || line.startsWith("---") ->
                                Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
                            line.startsWith("+") ->
                                if (isDarkTheme) DiffAddBgDark to DiffAddTextDark
                                else DiffAddBgLight to DiffAddTextLight
                            line.startsWith("-") ->
                                if (isDarkTheme) DiffDelBgDark to DiffDelTextDark
                                else DiffDelBgLight to DiffDelTextLight
                            line.startsWith("@@") ->
                                if (isDarkTheme) DiffHunkBgDark to DiffHunkTextDark
                                else DiffHunkBgLight to DiffHunkText
                            else ->
                                Color.Transparent to MaterialTheme.colorScheme.onSurface
                        }
                        Text(
                            text = line.ifEmpty { " " },
                            style = CodeTextStyle,
                            color = fg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .padding(horizontal = 12.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}
