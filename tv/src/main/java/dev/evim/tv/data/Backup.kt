package dev.evim.tv.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import android.util.JsonReader
import android.util.JsonToken
import dev.evim.tv.BuildConfig
import dev.evim.tv.R
import dev.evim.tv.data.home.SmartHome
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class Backup(private val context: Context) {
    private val store = FileStore(context)
    private val launcher = LauncherPrefs(context)
    private val keys = RemoteKeys(context)

    data class Location(val dir: File, val label: String, val usb: Boolean, val writable: Boolean = true)
    data class Candidate(val file: File, val location: Location, val modified: Long)

    fun locations(): List<Location> {
        if (!store.hasAccess) {
            store.grantAccess()
            if (!store.hasAccess) throw IOException()
        }
        @Suppress("DEPRECATION")
        val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return listOf(Location(download, context.getString(R.string.backup_download), usb = false)) +
            store.roots(includeReadOnly = true).filter { it.removable }
                .map { Location(it.dir, it.label, usb = true, writable = it.writable) }
    }

    fun candidates(locations: List<Location>): List<Candidate> =
        locations.flatMap { location ->
            val directories = if (location.usb) {
                listOf(location.dir, File(location.dir, Environment.DIRECTORY_DOWNLOADS))
            } else {
                listOf(location.dir)
            }
            directories.flatMap { dir ->
                dir.listFiles { file -> isBackupFile(file) && file.isFile }.orEmpty()
                    .map { Candidate(it, location, it.lastModified()) }
            }
        }.sortedWith(compareByDescending<Candidate> { filePattern.matchEntire(it.file.name)?.groupValues?.get(1) }
            .thenByDescending { it.modified })

    fun save(location: Location, appVersion: String, includeHome: Boolean, code: String?): File {
        val created = Instant.now()
        val home = if (includeHome) {
            check(BuildConfig.SMART_HOME)
            val file = SmartHome.configFile(context)
            if (file.exists()) readBackupObject(readBackupText(file)) else JSONObject()
        } else null
        val snapshot = BackupSnapshot(
            appVersion, created, BackupEdition.current,
            launcher.backupValues().toBackupJson(), keys.backupValues().toBackupJson(), home,
        )
        val contents = BackupFormat.encode(snapshot, code).toByteArray(Charsets.UTF_8)
        if (contents.size > MAX_FILE_BYTES) throw IOException()
        // Çıkarılmış bir USB'nin bağlama noktasını yeniden oluşturmaya çalışma.
        if (location.usb) {
            if (store.roots().none { it.removable && it.dir == location.dir }) throw IOException()
        } else if (!location.dir.isDirectory && !location.dir.mkdirs()) {
            throw IOException()
        }
        val prefix = context.getString(R.string.backup_filename_prefix)
        val base = "$prefix-${created.atZone(ZoneId.systemDefault()).toLocalDate()}"
        val file = generateSequence(1) { it + 1 }.map { index ->
            File(location.dir, if (index == 1) "$base.json" else "$base-$index.json")
        }.first { !it.exists() }
        file.writeBackupAtomically(contents)
        return file
    }

    fun read(file: File): BackupDocument = BackupFormat.decode(readBackupObject(readBackupText(file)))

    fun unlock(document: BackupDocument.Encrypted, code: String): BackupSnapshot {
        val snapshot = BackupFormat.decode(readBackupObject(BackupFormat.decrypt(document, code)), unlocked = true)
        return snapshot as? BackupSnapshot ?: throw BackupInvalidException()
    }

    fun restore(snapshot: BackupSnapshot, home: SmartHome?) {
        val launcherValues = snapshot.launcher.toBackupValues(launcher::backupType)
        val keyValues = snapshot.remoteKeys.toBackupValues(keys::backupType)
        try {
            launcher.validateBackupValues(launcherValues)
            require(keyValues.values.all { it is String && it.isNotBlank() })
        } catch (error: IllegalArgumentException) {
            throw BackupInvalidException(error)
        }

        val previousLauncher = launcher.backupValues()
        val previousKeys = keys.backupValues()
        try {
            launcher.restoreBackupValues(launcherValues)
            keys.replaceBackupValues(keyValues)
            // Ev yapılandırması kendi yükleyicisinde denetlenir, taşınır ve atomik olarak yazılır.
            snapshot.smartHome?.let { config -> home?.restoreBackup(config) }
        } catch (error: Exception) {
            // commit() diske yazamasa da belleği güncellemiş olabilir.
            runCatching { launcher.replaceBackupValues(previousLauncher) }.exceptionOrNull()?.let(error::addSuppressed)
            runCatching { keys.replaceBackupValues(previousKeys) }.exceptionOrNull()?.let(error::addSuppressed)
            if (error is JSONException) throw BackupInvalidException(error)
            throw error
        }
    }

    companion object {
        private val filePattern = Regex("""genius-tv-launcher-(?:backup|yedek)-(\d{4}-\d{2}-\d{2})(?:-\d+)?\.json""", RegexOption.IGNORE_CASE)

        fun isBackupFile(file: File): Boolean = filePattern.matches(file.name)
    }
}

internal fun File.writeBackupAtomically(contents: ByteArray) {
    val temp = File.createTempFile(".genius-", ".tmp", requireNotNull(parentFile))
    try {
        temp.outputStream().use {
            it.write(contents)
            it.fd.sync()
        }
        Files.move(temp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

private const val MAX_FILE_BYTES = 4 * 1024 * 1024

private fun readBackupText(file: File): String = file.inputStream().use { input ->
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (output.size() + count > MAX_FILE_BYTES) throw BackupInvalidException()
        output.write(buffer, 0, count)
    }
    try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString()
    } catch (error: IOException) {
        throw BackupInvalidException(error)
    }
}

// Android'in JSONObject okuyucusu gevşek olduğu için dosya girişinde katı okuyucu kullanılır.
private fun readBackupObject(text: String): JSONObject = try {
    JsonReader(text.reader()).use { reader ->
        val root = reader.readBackupValue(depth = 0) as? JSONObject ?: throw BackupInvalidException()
        if (reader.peek() != JsonToken.END_DOCUMENT) throw BackupInvalidException()
        root
    }
} catch (error: Exception) {
    if (error is BackupInvalidException) throw error
    throw BackupInvalidException(error)
}

private fun JsonReader.readBackupValue(depth: Int): Any {
    if (depth > 32) throw BackupInvalidException()
    return when (peek()) {
        JsonToken.BEGIN_OBJECT -> JSONObject().also { obj ->
            beginObject()
            while (hasNext()) {
                val key = nextName()
                if (obj.has(key)) throw BackupInvalidException()
                obj.put(key, readBackupValue(depth + 1))
            }
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> JSONArray().also { array ->
            beginArray()
            while (hasNext()) array.put(readBackupValue(depth + 1))
            endArray()
        }
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.STRING -> nextString()
        JsonToken.NUMBER -> nextString().let { it.toIntOrNull() ?: it.toLongOrNull() ?: it.toDouble() }
        JsonToken.NULL -> {
            nextNull()
            JSONObject.NULL
        }
        else -> throw BackupInvalidException()
    }
}

internal enum class BackupPrefType {
    TEXT, TEXT_SET, BOOLEAN, INT, FLOAT;

    fun read(value: Any): Any = when (this) {
        TEXT -> value as? String ?: throw BackupInvalidException()
        TEXT_SET -> (value as? JSONArray)?.let { array ->
            (0 until array.length()).mapTo(linkedSetOf()) { array.opt(it) as? String ?: throw BackupInvalidException() }
        } ?: throw BackupInvalidException()
        BOOLEAN -> value as? Boolean ?: throw BackupInvalidException()
        INT -> value as? Int ?: throw BackupInvalidException()
        FLOAT -> (value as? Number)?.toFloat()?.takeIf(Float::isFinite) ?: throw BackupInvalidException()
    }
}

internal fun SharedPreferences.replaceBackupValues(type: (String) -> BackupPrefType?, values: Map<String, Any?>) {
    val editor = edit()
    all.keys.filter { type(it) != null && it !in values }.forEach(editor::remove)
    for ((key, value) in values) {
        when (value) {
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Float -> editor.putFloat(key, value)
            else -> throw BackupInvalidException()
        }
    }
    if (!editor.commit()) throw IOException()
}

internal fun Map<String, Any?>.toBackupJson(): JSONObject = JSONObject().also { json ->
    for ((key, value) in toSortedMap()) {
        json.put(key, if (value is Set<*>) JSONArray(value.filterIsInstance<String>().sorted()) else value)
    }
}

internal fun JSONObject.toBackupValues(type: (String) -> BackupPrefType?): Map<String, Any> = buildMap {
    for (key in this@toBackupValues.keys()) {
        val prefType = type(key) ?: throw BackupInvalidException()
        put(key, prefType.read(this@toBackupValues.get(key)))
    }
}

internal enum class BackupEdition(val id: String) {
    FULL("full"), LITE("lite");

    companion object {
        val current get() = if (BuildConfig.SMART_HOME) FULL else LITE
    }
}

internal sealed interface BackupDocument {
    class Encrypted(val salt: ByteArray, val nonce: ByteArray, val ciphertext: ByteArray) : BackupDocument
}

internal data class BackupSnapshot(
    val appVersion: String,
    val createdAt: Instant,
    val edition: BackupEdition,
    val launcher: JSONObject,
    val remoteKeys: JSONObject,
    val smartHome: JSONObject? = null,
) : BackupDocument

internal class BackupInvalidException(cause: Throwable? = null) : IOException(cause)
internal class BackupVersionException : IOException()
internal class BackupCodeException : IOException()

internal object BackupFormat {
    const val VERSION = 1
    /** Yedek parolası; dosya ele geçirilirse kaba kuvvetle denenmesi pahalı olsun diye rakam kodu değil. */
    const val MIN_PASSWORD_LENGTH = 8
    private const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()
    private val domain = "genius-tv-launcher-backup-v$VERSION".toByteArray(Charsets.UTF_8)

    fun encode(snapshot: BackupSnapshot, code: String? = null): String {
        require(snapshot.smartHome == null || (code != null && snapshot.edition == BackupEdition.FULL))
        val sections = JSONObject().put("launcher", snapshot.launcher).put("remoteKeys", snapshot.remoteKeys)
        snapshot.smartHome?.let { sections.put("smartHome", it) }
        val json = JSONObject()
            .put("formatVersion", VERSION)
            .put("appVersion", snapshot.appVersion)
            .put("createdAt", snapshot.createdAt.toString())
            .put("edition", snapshot.edition.id)
            .put("sections", sections)
        if (code == null) return json.toString(2)

        // Sürüm dışındaki üstbilgi de şifrelenir. Her yedek için farklı tuz ve nonce üretilir.
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val ciphertext = cipher(Cipher.ENCRYPT_MODE, code, salt, nonce).doFinal(json.toString().toByteArray(Charsets.UTF_8))
        return JSONObject().put("formatVersion", VERSION)
            .put("salt", salt.base64()).put("nonce", nonce.base64()).put("ciphertext", ciphertext.base64())
            .toString(2)
    }

    fun decode(json: JSONObject, unlocked: Boolean = false): BackupDocument {
        val version = json.opt("formatVersion") as? Int ?: throw BackupInvalidException()
        if (version != VERSION) throw BackupVersionException()
        if (json.has("ciphertext") && !unlocked) {
            if (json.length() != 4) throw BackupInvalidException()
            val salt = json.base64("salt")
            val nonce = json.base64("nonce")
            val ciphertext = json.base64("ciphertext")
            if (salt.size != SALT_BYTES || nonce.size != NONCE_BYTES || ciphertext.size <= TAG_BITS / 8) {
                throw BackupInvalidException()
            }
            return BackupDocument.Encrypted(salt, nonce, ciphertext)
        }
        val sections = json.optJSONObject("sections") ?: throw BackupInvalidException()
        val edition = BackupEdition.entries.firstOrNull { it.id == json.opt("edition") } ?: throw BackupInvalidException()
        val smartHome = if (sections.has("smartHome")) {
            if (!unlocked || edition != BackupEdition.FULL) throw BackupInvalidException()
            sections.optJSONObject("smartHome") ?: throw BackupInvalidException()
        } else null
        val createdAt = runCatching { Instant.parse(json.text("createdAt")) }.getOrElse { throw BackupInvalidException(it) }
        if (createdAt.toEpochMilliOrNull() == null) throw BackupInvalidException()
        return BackupSnapshot(
            json.text("appVersion").takeIf { it.length <= 128 } ?: throw BackupInvalidException(), createdAt, edition,
            sections.optJSONObject("launcher") ?: throw BackupInvalidException(),
            sections.optJSONObject("remoteKeys") ?: throw BackupInvalidException(),
            smartHome,
        )
    }

    fun decrypt(document: BackupDocument.Encrypted, code: String): String {
        val bytes = try {
            cipher(Cipher.DECRYPT_MODE, code, document.salt, document.nonce).doFinal(document.ciphertext)
        } catch (_: AEADBadTagException) {
            throw BackupCodeException()
        }
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    }

    private fun cipher(mode: Int, code: String, salt: ByteArray, nonce: ByteArray): Cipher {
        require(code.length >= MIN_PASSWORD_LENGTH)
        val password = code.toCharArray()
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        password.fill('\u0000')
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(domain)
            }
        } finally {
            key.fill(0)
        }
    }

    private fun JSONObject.text(key: String): String = (opt(key) as? String)?.takeIf { it.isNotBlank() }
        ?: throw BackupInvalidException()

    private fun JSONObject.base64(key: String): ByteArray = try {
        Base64.getDecoder().decode(text(key))
    } catch (error: IllegalArgumentException) {
        throw BackupInvalidException(error)
    }

    private fun ByteArray.base64(): String = Base64.getEncoder().encodeToString(this)

    private fun Instant.toEpochMilliOrNull(): Long? = runCatching { toEpochMilli() }.getOrNull()
}
