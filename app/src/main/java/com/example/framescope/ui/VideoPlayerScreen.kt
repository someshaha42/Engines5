package com.example.framescope.ui

import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.ui.crop.ProjectMediaViewer
import java.io.File

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    filePath: String,
    onBack: () -> Unit,
    onOpenInCrop: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val initialFile = remember(filePath) { File(filePath) }

    // Discover sibling recorded videos so the user can swipe between recordings seamlessly
    val videoProjects = remember(filePath) {
        val parentDir = initialFile.parentFile
        val siblings = parentDir?.listFiles { f ->
            f.isFile && (f.extension.equals("mp4", ignoreCase = true) ||
                         f.extension.equals("mkv", ignoreCase = true) ||
                         f.extension.equals("webm", ignoreCase = true))
        }?.sortedByDescending { it.lastModified() } ?: listOf(initialFile)

        siblings.map { f ->
            val uriStr = Uri.fromFile(f).toString()
            CropProjectRecord(
                id = f.absolutePath,
                title = f.name,
                mediaTypeName = CropMediaType.VIDEO.name,
                sourceUriString = uriStr,
                exportedFilePath = f.absolutePath,
                localCopyPath = f.absolutePath,
                updatedAtMs = f.lastModified(),
                exportedAtMs = f.lastModified()
            )
        }
    }

    var activeProjectId by remember(filePath) { mutableStateOf(filePath) }
    val activeProject = remember(activeProjectId, videoProjects) {
        videoProjects.firstOrNull { it.id == activeProjectId } ?: videoProjects.firstOrNull() ?: CropProjectRecord(
            id = filePath,
            title = initialFile.name,
            mediaTypeName = CropMediaType.VIDEO.name,
            sourceUriString = Uri.fromFile(initialFile).toString(),
            exportedFilePath = filePath,
            localCopyPath = filePath,
            updatedAtMs = initialFile.lastModified(),
            exportedAtMs = initialFile.lastModified()
        )
    }

    ProjectMediaViewer(
        project = activeProject,
        projects = videoProjects,
        isExportingForShare = false,
        exportProgress = 0f,
        exportStatusText = "",
        onBack = onBack,
        onSelectProject = { nextProj ->
            activeProjectId = nextProj.id
        },
        onOpenProject = { proj ->
            if (onOpenInCrop != null) {
                onOpenInCrop(proj.exportedFilePath ?: proj.id)
            } else {
                onBack()
            }
        },
        onShareProject = { proj ->
            val shareFile = File(proj.exportedFilePath ?: proj.id)
            if (shareFile.exists() && shareFile.length() > 0L) {
                runCatching {
                    val shareUri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        shareFile
                    )
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share Recording"))
                }
            }
        },
        onCancelShareExport = {},
        onCropProject = onOpenInCrop?.let { cb ->
            { proj -> cb(proj.exportedFilePath ?: proj.id) }
        }
    )
}
