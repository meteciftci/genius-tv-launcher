package dev.evim.tv.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class BackupTest {
    private val launcher = mapOf(
        "order" to "com.example.app,com.example.other",
        "hidden" to setOf("com.example.hidden", "com.example.other"),
        "pin" to "tuz:özet",
        "city" to "İstanbul",
        "lat" to 41.0082f,
        "color_com.example.app" to -65536,
        "remote_enabled" to true,
    )
    private val launcherTypes = mapOf(
        "order" to BackupPrefType.TEXT,
        "hidden" to BackupPrefType.TEXT_SET,
        "pin" to BackupPrefType.TEXT,
        "city" to BackupPrefType.TEXT,
        "lat" to BackupPrefType.FLOAT,
        "color_com.example.app" to BackupPrefType.INT,
        "remote_enabled" to BackupPrefType.BOOLEAN,
    )
    private val remoteKeys = mapOf("1001" to "home", "194" to "com.example.app")
    private val snapshot = BackupSnapshot(
        appVersion = "2026.12.0",
        createdAt = Instant.parse("2026-12-04T18:00:00Z"),
        edition = BackupEdition.FULL,
        launcher = launcher.toBackupJson(),
        remoteKeys = remoteKeys.toBackupJson(),
    )

    @Test
    fun settingsRoundTrip() {
        val restored = BackupFormat.decode(JSONObject(BackupFormat.encode(snapshot))) as BackupSnapshot

        assertEquals(snapshot.appVersion, restored.appVersion)
        assertEquals(snapshot.createdAt, restored.createdAt)
        assertEquals(snapshot.edition, restored.edition)
        assertEquals(launcher, restored.launcher.toBackupValues(launcherTypes::get))
        assertEquals(remoteKeys, restored.remoteKeys.toBackupValues { BackupPrefType.TEXT })
        assertNull(restored.smartHome)
    }

    @Test
    fun encryptedRoundTripAndWrongCode() {
        val home = JSONObject("""{"eufy":[{"password":"test-cihaz-parolası"}]}""")
        val code = "kumanda-2026"
        val text = BackupFormat.encode(snapshot.copy(smartHome = home), code)
        assertFalse(text.contains("test-cihaz-parolası"))
        assertFalse(text.contains("appVersion"))
        assertFalse(text.contains("sections"))
        val encrypted = BackupFormat.decode(JSONObject(text)) as BackupDocument.Encrypted

        val decrypted = JSONObject(BackupFormat.decrypt(encrypted, code))
        val restored = BackupFormat.decode(decrypted, unlocked = true) as BackupSnapshot
        assertEquals(home.toString(), restored.smartHome?.toString())
        assertEquals(launcher, restored.launcher.toBackupValues(launcherTypes::get))
        assertThrows(BackupCodeException::class.java) { BackupFormat.decrypt(encrypted, "kumanda-2027") }

        val changed = encrypted.ciphertext.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        val corrupted = BackupDocument.Encrypted(encrypted.salt, encrypted.nonce, changed)
        assertThrows(BackupCodeException::class.java) { BackupFormat.decrypt(corrupted, code) }
    }

    @Test
    fun rejectsUnsupportedVersionAndPlaintextCredentials() {
        val plain = JSONObject(BackupFormat.encode(snapshot))
        val newer = JSONObject(plain.toString()).put("formatVersion", BackupFormat.VERSION + 1)
        assertThrows(BackupVersionException::class.java) { BackupFormat.decode(newer) }

        plain.getJSONObject("sections").put("smartHome", JSONObject())
        assertThrows(BackupInvalidException::class.java) { BackupFormat.decode(plain) }
        plain.put("edition", "lite")
        assertThrows(BackupInvalidException::class.java) { BackupFormat.decode(plain, unlocked = true) }
    }
}
