package com.example.framescope.caption

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists per-project caption segments, word timings, animation styles, transform, and settings
 * in app-private JSON files so reopening a Caption project restores everything cleanly.
 */
class CaptionProjectRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val dir: File
        get() = File(context.filesDir, "caption_projects").apply { if (!exists()) mkdirs() }

    private fun fileFor(projectId: String): File {
        val safe = projectId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "caption_data_$safe.json")
    }

    suspend fun load(projectId: String): CaptionProjectData? = withContext(Dispatchers.IO) {
        val f = fileFor(projectId)
        if (!f.exists() || f.length() == 0L) return@withContext null
        runCatching {
            json.decodeFromString<CaptionProjectData>(f.readText())
        }.getOrNull()
    }

    suspend fun save(data: CaptionProjectData) = withContext(Dispatchers.IO) {
        runCatching {
            val f = fileFor(data.projectId)
            val tmp = File(dir, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(data.copy(updatedAtMs = System.currentTimeMillis())))
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        }
    }

    suspend fun delete(projectId: String) = withContext(Dispatchers.IO) {
        runCatching {
            fileFor(projectId).delete()
        }
    }
}
