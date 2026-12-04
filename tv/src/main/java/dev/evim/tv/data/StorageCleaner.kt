package dev.evim.tv.data

import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

internal enum class CleanupCategory { LARGE, JUNK, EMPTY_FOLDER }

internal data class CleanupItem(
    val root: StorageRoot,
    val file: File,
    val size: Long,
    val category: CleanupCategory,
    val preselected: Boolean,
    val attributes: BasicFileAttributes,
) {
    val relativePath: String get() = file.toRelativeString(root.dir)
}

internal data class CleanupResult(val freedBytes: Long, val failedCount: Int)

internal object StorageCleaner {
    private const val LARGE_FILE_BYTES = 100_000_000L
    private val junkExtensions = setOf("tmp", "temp", "log", "bak", "old", "part", "crdownload")
    private val backupExtensions = setOf("bak", "old")
    private val thumbnailExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    private val legacyThumbnailCacheName = Regex("\\.thumbdata[0-9]+--?[0-9]+")

    private enum class Cache { THUMBNAILS, LOST_DIR }

    private val audioFolders = listOf(
        Environment.DIRECTORY_ALARMS,
        Environment.DIRECTORY_MUSIC,
        Environment.DIRECTORY_NOTIFICATIONS,
        Environment.DIRECTORY_PODCASTS,
        Environment.DIRECTORY_RINGTONES,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Environment.DIRECTORY_AUDIOBOOKS else "Audiobooks",
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Environment.DIRECTORY_RECORDINGS else "Recordings",
    ).map { it.lowercase(Locale.ROOT) }.toSet()
    private val dcim = Environment.DIRECTORY_DCIM.lowercase(Locale.ROOT)
    private val downloads = Environment.DIRECTORY_DOWNLOADS.lowercase(Locale.ROOT)
    private val movies = Environment.DIRECTORY_MOVIES.lowercase(Locale.ROOT)
    private val screenshots = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        Environment.DIRECTORY_SCREENSHOTS
    } else {
        "Screenshots"
    }).lowercase(Locale.ROOT)
    private val publicFolders = audioFolders + setOf(
        dcim,
        downloads,
        movies,
        Environment.DIRECTORY_DOCUMENTS.lowercase(Locale.ROOT),
        Environment.DIRECTORY_PICTURES.lowercase(Locale.ROOT),
    )
    private val androidFolders = setOf("data", "obb", "media", "sandbox")

    /** Her öğeden önce iptali denetler; ilerlemeyi ekranı yormamak için aralıklı bildirir. */
    suspend fun scan(roots: List<StorageRoot>, onProgress: (Int) -> Unit): List<CleanupItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<CleanupItem>()
        var visited = 0
        var lastUpdate = System.nanoTime()

        fun visit() {
            ensureActive()
            visited++
            val now = System.nanoTime()
            if (now - lastUpdate >= 100_000_000L) {
                lastUpdate = now
                onProgress(visited)
            }
        }

        fun scanFolder(root: StorageRoot, dir: File, hidden: Boolean, cache: Cache?, inDownloads: Boolean): Boolean {
            ensureActive()
            val children = try {
                dir.listFiles()
            } catch (_: SecurityException) {
                null
            } ?: return false
            val atRoot = dir == root.dir
            val atRootChild = dir.parentFile == root.dir
            val folderName = dir.name.lowercase(Locale.ROOT)
            val atAndroid = atRootChild && folderName == "android"
            var empty = true
            for (file in children) {
                visit()
                val name = file.name.lowercase(Locale.ROOT)
                // Atlanan ya da okunamayan bir öğe varsa üst klasör boş sayılmaz.
                if (name == ".nomedia" || name == ".database_uuid" || (atAndroid && (name == "data" || name == "obb"))) {
                    empty = false
                    continue
                }
                val attrs = attributes(file)
                val isHidden = hidden || name.startsWith('.')
                if (attrs?.isDirectory == true) {
                    val childCache = when {
                        name == ".thumbnails" -> Cache.THUMBNAILS
                        atRoot && name == "lost.dir" -> Cache.LOST_DIR
                        else -> cache
                    }
                    val childInDownloads = inDownloads || (atRoot && name == downloads)
                    val childEmpty = scanFolder(root, file, isHidden, childCache, childInDownloads)
                    // Standart klasörlerin içi taranır; klasörün kendisi silme adayı olmaz.
                    val protectedFolder = when {
                        atRoot -> name in publicFolders || name == "android" || name == screenshots
                        atAndroid -> name in androidFolders
                        atRootChild -> (folderName == dcim && name == "camera") ||
                            (folderName == movies && name == "captures") ||
                            (folderName in publicFolders && name == screenshots) ||
                            (folderName in audioFolders && name in audioFolders)
                        else -> false
                    }
                    if (childEmpty && !protectedFolder && childCache != Cache.THUMBNAILS && (!isHidden || childCache == Cache.LOST_DIR)) {
                        val category = if (isHidden) CleanupCategory.JUNK else CleanupCategory.EMPTY_FOLDER
                        items += CleanupItem(root, file, 0L, category, preselected = true, attributes = attrs)
                    } else {
                        empty = false
                    }
                } else {
                    empty = false
                    if (attrs?.isRegularFile != true) continue
                    val size = attrs.size()
                    val extension = name.substringAfterLast('.', missingDelimiterValue = "")
                    val installer = inDownloads && extension == "apk"
                    // Bir dosya listede bir kez görünür; İndirilenler'deki APK'lar elle seçilir.
                    val category = when {
                        cache == Cache.THUMBNAILS -> {
                            if (!isThumbnail(file, name, extension)) continue
                            CleanupCategory.JUNK
                        }
                        installer || cache == Cache.LOST_DIR || size == 0L || extension in junkExtensions -> CleanupCategory.JUNK
                        !isHidden && size >= LARGE_FILE_BYTES -> CleanupCategory.LARGE
                        else -> continue
                    }
                    // .bak/.old kullanıcının tek yedeği olabilir; listelenir ama elle seçilir
                    val maybeBackup = extension in backupExtensions
                    items += CleanupItem(root, file, size, category, !installer && !maybeBackup && category == CleanupCategory.JUNK, attrs)
                }
            }
            return empty
        }

        for (root in roots) {
            ensureActive()
            if (attributes(root.dir)?.isDirectory == true) {
                scanFolder(root, root.dir, hidden = false, cache = null, inDownloads = false)
            }
        }
        onProgress(visited)
        items.sortByDescending { it.size }
        ensureActive()
        items
    }

    private fun isThumbnail(file: File, name: String, extension: String): Boolean {
        // Eski Android sürümlerinde küçük resimler .thumbdata dosyalarında tutulur.
        if (legacyThumbnailCacheName.matches(name)) return true
        if (name.startsWith('.') || extension !in thumbnailExtensions) return false
        // Uzantıya güvenmeden yalnızca resmin başlığını oku.
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return try {
            Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { BitmapFactory.decodeStream(it, null, options) }
            options.outWidth > 0 && options.outHeight > 0
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    suspend fun delete(items: Collection<CleanupItem>): CleanupResult = withContext(Dispatchers.IO) {
        var freedBytes = 0L
        var failedCount = 0
        // Alt klasörler önce silinir. Silme özyinelemeli değil; seçilmeyen ya da sonradan eklenen öğeler korunur.
        for (item in items.sortedByDescending { it.file.toPath().nameCount }) {
            ensureActive()
            if (deleteItem(item)) freedBytes += item.size else failedCount++
        }
        CleanupResult(freedBytes, failedCount)
    }

    private fun deleteItem(item: CleanupItem): Boolean {
        // Tarama ile onay arasında bir klasörün yerine simgesel bağlantı konmuş olabilir.
        var parent = item.root.dir.toPath()
        if (attributes(parent.toFile())?.isDirectory != true) return false
        val relativeParent = parent.relativize(item.file.toPath()).parent
        if (relativeParent != null) {
            for (part in relativeParent) {
                parent = parent.resolve(part)
                if (attributes(parent.toFile())?.isDirectory != true) return false
            }
        }

        val current = attributes(item.file) ?: return false
        val scanned = item.attributes
        if (current.fileKey() != scanned.fileKey() || current.isDirectory != scanned.isDirectory) return false
        if (!scanned.isDirectory) {
            if (!current.isRegularFile || current.size() != item.size || current.lastModifiedTime() != scanned.lastModifiedTime()) return false
        }

        return try {
            Files.deleteIfExists(item.file.toPath())
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun attributes(file: File): BasicFileAttributes? = try {
        // Normal dosya ve klasörler dışında hiçbir öğe aday olmaz; bağlantı hedefi okunmaz.
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
