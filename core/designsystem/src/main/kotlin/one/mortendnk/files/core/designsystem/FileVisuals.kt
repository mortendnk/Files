/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import one.mortendnk.files.core.filesystem.FileCategory

fun FileCategory.icon(): ImageVector = when (this) {
    FileCategory.FOLDER -> Icons.Outlined.Folder
    FileCategory.IMAGE, FileCategory.RAW_IMAGE -> Icons.Outlined.Image
    FileCategory.VIDEO -> Icons.Outlined.VideoFile
    FileCategory.AUDIO -> Icons.Outlined.AudioFile
    FileCategory.PDF -> Icons.Outlined.PictureAsPdf
    FileCategory.TEXT, FileCategory.MARKDOWN -> Icons.AutoMirrored.Outlined.TextSnippet
    FileCategory.CODE -> Icons.Outlined.Code
    FileCategory.STRUCTURED -> Icons.Outlined.DataObject
    FileCategory.TABLE, FileCategory.OFFICE_SPREADSHEET -> Icons.Outlined.TableChart
    FileCategory.OFFICE_DOCUMENT -> Icons.Outlined.Description
    FileCategory.OFFICE_PRESENTATION -> Icons.Outlined.Slideshow
    FileCategory.EBOOK -> Icons.Outlined.MenuBook
    FileCategory.APK -> Icons.Outlined.Android
    FileCategory.FONT -> Icons.Outlined.FontDownload
    FileCategory.ARCHIVE -> Icons.Outlined.FolderZip
    FileCategory.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

@Composable
private fun FileCategory.tint(): Color {
    val c = MaterialTheme.colorScheme
    return when (this) {
        FileCategory.FOLDER -> c.primary
        FileCategory.IMAGE, FileCategory.RAW_IMAGE, FileCategory.VIDEO -> c.tertiary
        FileCategory.AUDIO -> c.secondary
        FileCategory.PDF -> c.error
        else -> c.onSurfaceVariant
    }
}

/**
 * Rounded file preview: shows the type icon immediately and replaces it with the thumbnail once
 * [thumbnailModel] loaded successfully. A failed or missing thumbnail simply keeps the icon.
 */
@Composable
fun FileThumbnail(
    category: FileCategory,
    thumbnailModel: Any?,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    var loaded by remember(thumbnailModel) { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Icon(
                category.icon(),
                contentDescription = null,
                tint = category.tint(),
                modifier = Modifier.padding(size / 5).fillMaxSize(),
            )
        }
        if (thumbnailModel != null) {
            AsyncImage(
                model = thumbnailModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { loaded = true },
                onError = { loaded = false },
            )
        }
    }
}
