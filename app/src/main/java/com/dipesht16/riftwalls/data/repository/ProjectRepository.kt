package com.dipesht16.riftwalls.data.repository

import android.content.Context
import com.dipesht16.riftwalls.data.model.WallpaperConfig
import com.dipesht16.riftwalls.data.model.WallpaperData
import com.dipesht16.riftwalls.data.model.WallpaperProject
import com.dipesht16.riftwalls.data.service.FileManager
import com.dipesht16.riftwalls.ui.components.renderProjectThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/**
 * JSON-backed CRUD repository for WallpaperProject objects stored in app filesDir.
 */
class ProjectRepository(private val context: Context) {

    private val json = WallpaperProject.projectJson
    private val storageFile: File
        get() = File(context.filesDir, "projects.json")

    private fun readProjectsLocked(): MutableList<WallpaperProject> {
        cachedProjects?.let { return it.toMutableList() }
        val file = storageFile
        val loaded = if (!file.exists()) {
            emptyList()
        } else {
            try {
                val raw = file.readText()
                if (raw.isBlank()) emptyList()
                else json.decodeFromString<List<WallpaperProject>>(raw)
            } catch (_: Exception) {
                emptyList()
            }
        }
        cachedProjects = loaded
        return loaded.toMutableList()
    }

    private fun writeProjectsLocked(projects: List<WallpaperProject>) {
        val tmp = File(context.filesDir, "projects.json.tmp")
        tmp.outputStream().use { out ->
            out.write(json.encodeToString(projects).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        val target = storageFile
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        cachedProjects = projects.toList()
    }

    suspend fun getAllProjects(): List<WallpaperProject> = withContext(Dispatchers.IO) {
        mutex.withLock {
            readProjectsLocked().sortedByDescending { it.modifiedAtMillis }
        }
    }

    suspend fun saveProject(project: WallpaperProject) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val list = readProjectsLocked()
            val idx = list.indexOfFirst { it.id == project.id }
            if (idx >= 0) {
                list[idx] = project
            } else {
                list.add(project)
            }
            writeProjectsLocked(list)
        }
    }

    suspend fun setActive(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val list = readProjectsLocked().map { p ->
                p.copy(isActive = p.id == id)
            }
            writeProjectsLocked(list)
        }
    }

    suspend fun duplicateProject(project: WallpaperProject) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val newOriginal = copyFile(project.originalImagePath, "original")
        val newForeground = copyFile(project.foregroundImagePath, "foreground")
        val newInpainted = copyFile(project.inpaintedBackgroundPath, "inpainted")
        val newDepthMap = copyFile(project.depthMapPath, "depth")
        val newThumb = copyFile(project.thumbnailPath, "thumb")

        val copy = project.copy(
            id = UUID.randomUUID().toString(),
            name = "${project.name} Copy",
            createdAtMillis = now,
            modifiedAtMillis = now,
            isActive = false,
            thumbnailPath = newThumb,
            originalImagePath = newOriginal,
            foregroundImagePath = newForeground,
            inpaintedBackgroundPath = newInpainted,
            depthMapPath = newDepthMap
        )
        saveProject(copy)
    }

    companion object {
        const val ACTIVE_EXPLORE_PROJECT_ID = "active_explore_wallpaper"
        private val mutex = Mutex()
        private var cachedProjects: List<WallpaperProject>? = null
    }

    suspend fun saveImportedProject(
        name: String,
        originalPath: String?,
        foregroundPath: String?,
        config: WallpaperConfig,
        inpaintedPath: String? = null,
        depthMapPath: String? = null,
        setAsActive: Boolean = true
    ): WallpaperProject = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val copiedOriginal = copyFile(originalPath, "original") ?: originalPath
        val copiedForeground = copyFile(foregroundPath, "foreground") ?: foregroundPath
        val copiedInpainted = copyFile(inpaintedPath, "inpainted") ?: inpaintedPath
        val copiedDepthMap = copyFile(depthMapPath, "depth") ?: depthMapPath
        val localData = WallpaperData(
            originalImagePath = copiedOriginal,
            sourceImagePath = copiedOriginal,
            foregroundImagePath = copiedForeground,
            inpaintedBackgroundPath = copiedInpainted,
            depthMapPath = copiedDepthMap
        )
        val thumbPath = renderProjectThumbnail(context, localData, config)?.let { bmp ->
            try {
                FileManager.saveThumbnail(context, bmp)
            } finally {
                bmp.recycle()
            }
        }
        val encodedConfig = WallpaperProject.encodeConfig(config)
        val project = WallpaperProject(
            id = ACTIVE_EXPLORE_PROJECT_ID,
            name = name.ifBlank { "Explore Wallpaper" },
            createdAtMillis = now,
            modifiedAtMillis = now,
            thumbnailPath = thumbPath,
            isActive = setAsActive,
            originalImagePath = copiedOriginal,
            foregroundImagePath = copiedForeground,
            inpaintedBackgroundPath = copiedInpainted,
            depthMapPath = copiedDepthMap,
            configJson = encodedConfig,
            originalConfigJson = encodedConfig
        )
        var replacedProject: WallpaperProject? = null
        try {
            mutex.withLock {
                val existing = readProjectsLocked()
                val prevIdx = existing.indexOfFirst { it.id == ACTIVE_EXPLORE_PROJECT_ID }
                if (prevIdx >= 0) {
                    replacedProject = existing.removeAt(prevIdx)
                }
                val list = if (setAsActive) {
                    existing.map { it.copy(isActive = false) }.toMutableList()
                } else {
                    existing
                }
                list.add(project)
                writeProjectsLocked(list)
            }
        } catch (e: Exception) {
            if (thumbPath != null) FileManager.deleteImage(thumbPath)
            if (copiedOriginal != originalPath) FileManager.deleteImage(copiedOriginal)
            if (copiedForeground != foregroundPath) FileManager.deleteImage(copiedForeground)
            if (copiedInpainted != inpaintedPath) FileManager.deleteImage(copiedInpainted)
            if (copiedDepthMap != depthMapPath) FileManager.deleteImage(copiedDepthMap)
            throw e
        }
        replacedProject?.let { old ->
            if (old.thumbnailPath != thumbPath) FileManager.deleteImage(old.thumbnailPath)
            if (old.originalImagePath != copiedOriginal) FileManager.deleteImage(old.originalImagePath)
            if (old.foregroundImagePath != copiedForeground) FileManager.deleteImage(old.foregroundImagePath)
            if (old.inpaintedBackgroundPath != copiedInpainted) FileManager.deleteImage(old.inpaintedBackgroundPath)
            if (old.depthMapPath != copiedDepthMap) FileManager.deleteImage(old.depthMapPath)
        }
        project
    }

    suspend fun deleteProject(id: String, deleteFiles: Boolean = true) = withContext(Dispatchers.IO) {
        var toDelete: WallpaperProject? = null
        mutex.withLock {
            val list = readProjectsLocked()
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) {
                toDelete = list.removeAt(idx)
                writeProjectsLocked(list)
            }
        }
        if (deleteFiles) {
            toDelete?.let { project ->
                FileManager.deleteImage(project.thumbnailPath)
                FileManager.deleteImage(project.originalImagePath)
                FileManager.deleteImage(project.foregroundImagePath)
                FileManager.deleteImage(project.inpaintedBackgroundPath)
                FileManager.deleteImage(project.depthMapPath)
            }
        }
    }

    suspend fun getProject(id: String): WallpaperProject? = withContext(Dispatchers.IO) {
        mutex.withLock {
            readProjectsLocked().firstOrNull { it.id == id }
        }
    }

    private fun copyFile(sourcePath: String?, prefix: String): String? {
        if (sourcePath.isNullOrEmpty()) return null
        return try {
            val sourceFile = File(sourcePath)
            if (!sourceFile.exists()) return null
            val wallpapersDir = FileManager.getAppDirectory(context)
            val timestamp = System.currentTimeMillis()
            val uid = UUID.randomUUID().toString().take(8)
            val ext = sourceFile.extension.lowercase().let {
                if (it.isNotEmpty()) ".$it" else if (prefix == "original") ".jpg" else ".png"
            }
            val destFile = File(wallpapersDir, "${prefix}_${timestamp}_$uid$ext")
            sourceFile.copyTo(destFile, overwrite = true)
            destFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }
}
