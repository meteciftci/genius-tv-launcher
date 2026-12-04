package dev.evim.tv.data.home

import dev.evim.tv.data.CredentialsUnavailableException
import dev.evim.tv.data.CredentialsUnavailableException.Reason
import dev.evim.tv.data.SealedFormat
import dev.evim.tv.data.SecretCipher
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.KeyStoreException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.KeyGenerator

class SmartHomeLoadTest {
    @get:Rule val folder = TemporaryFolder()

    private class FakeCipher : SecretCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var encryptFailure: Exception? = null
        var decryptFailure: Exception? = null
        var decryptCalls = 0

        override fun encrypt(plain: ByteArray): ByteArray {
            encryptFailure?.let { throw it }
            return SealedFormat.seal(plain, key)
        }

        override fun decrypt(sealed: ByteArray): ByteArray {
            decryptCalls++
            decryptFailure?.let { throw it }
            return SealedFormat.open(sealed, key)
        }
    }

    private fun config(prefix: String) = JSONObject(
        """
        {
          "tuya": [{"id":"${prefix}-relay","name":"Lamba","local_key":"tuya-key"}],
          "dyson": [{"serial":"${prefix}-dyson","name":"Temizleyici","credential":"dyson-key","product_type":"527K"}],
          "eufy": [{"id":"${prefix}-camera","name":"Kamera","ip":"192.168.1.40","user":"user","password":"password"}]
        }
        """.trimIndent(),
    )

    private fun home(file: File, cipher: SecretCipher): SmartHome =
        SmartHome(file, cipher, { error("Ağ taraması beklenmiyor") }, { error("Ağ taraması beklenmiyor") })

    @Test
    fun migrationWriteFailureKeepsPrimaryDevicesAndDoesNotOpenLastGood() {
        for (failure in listOf(ProviderException(), KeyStoreException(), IOException())) {
            val dir = folder.newFolder()
            val primary = File(dir, "home.json")
            val good = File(dir, "home.json.good")
            val plain = config("current").toString(2)
            val cipher = FakeCipher()
            val backup = HomeSecrets.seal(config("older"), cipher).toString()
            primary.writeText(plain)
            good.writeText(backup)
            cipher.encryptFailure = failure
            val home = home(primary, cipher)

            home.load()

            assertEquals(setOf("current-relay"), home.tuyaIds)
            assertEquals(setOf("current-dyson"), home.dysonSerials)
            assertTrue(home.hasCamera("current-camera"))
            assertFalse(home.credentialsLost)
            assertEquals(0, cipher.decryptCalls)
            assertEquals(plain, primary.readText())
            assertEquals(backup, good.readText())
            assertFalse(File(dir, "home.json.broken").exists())

            cipher.encryptFailure = null
            home.load()
            assertFalse(HomeSecrets.hasPlaintextSecrets(JSONObject(primary.readText())))
            assertEquals(primary.readText(), good.readText())
        }
    }

    @Test
    fun failedValidationKeepsAllPreviouslyLoadedDeviceMaps() {
        val primary = folder.newFile("home.json")
        val cipher = FakeCipher()
        primary.writeText(config("current").toString())
        val home = home(primary, cipher)
        home.load()
        File(folder.root, "home.json.good").delete()
        val invalid = config("invalid")
        invalid.getJSONArray("dyson").getJSONObject(0).remove("credential")
        primary.writeText(invalid.toString())

        assertThrows(JSONException::class.java) { home.load() }

        assertFalse(home.credentialsLost)
        assertEquals(setOf("current-relay"), home.tuyaIds)
        assertEquals(setOf("current-dyson"), home.dysonSerials)
        assertTrue(home.hasCamera("current-camera"))
        assertFalse(home.hasCamera("invalid-camera"))
    }

    @Test
    fun corruptedCiphertextRecoversLastGoodAndStripsPlaintextFromBrokenCopy() {
        val primary = folder.newFile("home.json")
        val good = folder.newFile("home.json.good")
        val cipher = FakeCipher()
        val sealed = HomeSecrets.seal(config("current"), cipher)
        good.writeText(sealed.toString())
        val damaged = Base64.getDecoder().decode(sealed.getString("secrets"))
        damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
        val mixed = config("current")
            .put("secrets", Base64.getEncoder().encodeToString(damaged))
            .put("secrets_version", HomeSecrets.SECRETS_VERSION)
        primary.writeText(mixed.toString())
        val home = home(primary, cipher)

        home.load()

        assertFalse(home.credentialsLost)
        assertEquals(setOf("current-relay"), home.tuyaIds)
        val restored = JSONObject(primary.readText())
        assertEquals(sealed.getString("secrets"), restored.getString("secrets"))
        val broken = JSONObject(File(folder.root, "home.json.broken").readText())
        assertFalse(HomeSecrets.hasPlaintextSecrets(broken))
        assertEquals(mixed.getString("secrets"), broken.getString("secrets"))
        assertEquals("current-camera", broken.getJSONArray("eufy").getJSONObject(0).getString("id"))
    }

    @Test
    fun malformedJsonIsSealedBeforeRestoringLastGood() {
        val primary = folder.newFile("home.json")
        val good = folder.newFile("home.json.good")
        val cipher = FakeCipher()
        val malformed = """{"tuya":[{"id":"relay","local_key":"unsealed-key"}"""
        primary.writeText(malformed)
        good.writeText(HomeSecrets.seal(config("current"), cipher).toString())
        val home = home(primary, cipher)

        home.load()

        assertEquals(setOf("current-relay"), home.tuyaIds)
        assertEquals(good.readText(), primary.readText())
        val broken = File(folder.root, "home.json.broken").readText()
        assertFalse(broken.contains("unsealed-key"))
        val sealed = Base64.getDecoder().decode(JSONObject(broken).getString("sealed_original"))
        assertEquals(malformed, cipher.decrypt(sealed).toString(Charsets.UTF_8))
    }

    @Test
    fun transientFailureAbortsAddWithoutResettingDevicesOrWritingLockedCopy() {
        val primary = folder.newFile("home.json")
        val cipher = FakeCipher()
        primary.writeText(config("current").toString())
        val home = home(primary, cipher)
        home.load()
        val before = primary.readText()
        cipher.decryptFailure = CredentialsUnavailableException(reason = Reason.TEMPORARY)

        assertThrows(CredentialsUnavailableException::class.java) {
            home.addCamera("Yeni kamera", EufyCamera("192.168.1.41", "user", "password"), "user", "password", null)
        }

        assertEquals(setOf("current-relay"), home.tuyaIds)
        assertEquals(before, primary.readText())
        assertFalse(home.credentialsLost)
        assertFalse(File(folder.root, "home.json.locked").exists())
    }

    @Test
    fun lastGoodProtectsTheKeyWhenPrimaryHasNoSealedSecrets() {
        val primary = folder.newFile("home.json")
        val good = folder.newFile("home.json.good")
        val cipher = FakeCipher()
        primary.writeText(config("current").toString())
        good.writeText(HomeSecrets.seal(config("older"), cipher).toString())
        val home = home(primary, cipher)

        assertTrue(home.hasRecoverableSecrets())
        cipher.decryptFailure = CredentialsUnavailableException(reason = Reason.TEMPORARY)
        assertTrue(home.hasRecoverableSecrets())
        cipher.decryptFailure = CredentialsUnavailableException(reason = Reason.PERMANENT)
        assertFalse(home.hasRecoverableSecrets())
        cipher.decryptFailure = CredentialsUnavailableException(reason = Reason.INVALID_FORMAT)
        assertFalse(home.hasRecoverableSecrets())
    }

    @Test
    fun invalidEnvelopeAllowsAddAfterWritingLockedCopy() {
        val primary = folder.newFile("home.json")
        val cipher = FakeCipher()
        val invalid = HomeSecrets.seal(config("current"), cipher).put("secrets_version", -1)
        primary.writeText(invalid.toString())
        val home = home(primary, cipher)

        val error = assertThrows(CredentialsUnavailableException::class.java) { home.load() }
        assertEquals(Reason.INVALID_FORMAT, error.reason)
        assertTrue(home.credentialsLost)

        home.addCamera("Yeni kamera", EufyCamera("192.168.1.41", "user", "password"), "user", "password", null)

        val locked = JSONObject(File(folder.root, "home.json.locked").readText())
        assertEquals(invalid.getString("secrets"), locked.getString("secrets"))
        assertEquals("Yeni kamera", home.exportConfig().getJSONArray("eufy").getJSONObject(0).getString("name"))
        assertFalse(home.credentialsLost)
    }

    @Test
    fun unreadableLastGoodBlocksResetWithoutReportingCredentialLoss() {
        val primary = folder.newFile("home.json")
        val good = folder.newFile("home.json.good")
        val cipher = FakeCipher()
        val sealed = HomeSecrets.seal(config("current"), cipher)
        val backup = sealed.toString()
        val invalid = sealed.put("secrets_version", -1).toString()
        primary.writeText(invalid)
        good.writeText(backup)
        val home = home(primary, cipher)

        for (failure in listOf(CredentialsUnavailableException(reason = Reason.TEMPORARY), ProviderException(), IOException())) {
            cipher.decryptFailure = failure
            assertEquals(failure, assertThrows(Exception::class.java) { home.load() })
            assertEquals(failure, assertThrows(Exception::class.java) {
                home.addCamera("Yeni kamera", EufyCamera("192.168.1.41", "user", "password"), "user", "password", null)
            })
            assertFalse(home.credentialsLost)
            assertEquals(invalid, primary.readText())
            assertEquals(backup, good.readText())
            assertFalse(File(folder.root, "home.json.locked").exists())
        }

        cipher.decryptFailure = null
        home.addCamera("Yeni kamera", EufyCamera("192.168.1.41", "user", "password"), "user", "password", null)
        assertEquals(setOf("current-relay"), home.tuyaIds)
        assertFalse(home.credentialsLost)
    }

    @Test
    fun laterSuccessfulLoadClearsCredentialWarning() {
        val primary = folder.newFile("home.json")
        val cipher = FakeCipher()
        primary.writeText(HomeSecrets.seal(config("current"), cipher).toString())
        val home = home(primary, cipher)
        cipher.decryptFailure = CredentialsUnavailableException(reason = Reason.PERMANENT)

        assertThrows(CredentialsUnavailableException::class.java) { home.load() }
        assertTrue(home.credentialsLost)

        cipher.decryptFailure = null
        home.load()

        assertEquals(setOf("current-relay"), home.tuyaIds)
        assertFalse(home.credentialsLost)
    }

    @Test
    fun permanentFailureAllowsAddAfterWritingSanitizedLockedCopy() {
        val primary = folder.newFile("home.json")
        val cipher = FakeCipher()
        val mixed = config("current")
        val sealed = HomeSecrets.seal(mixed, cipher)
        mixed.put("secrets", sealed.getString("secrets")).put("secrets_version", HomeSecrets.SECRETS_VERSION)
        primary.writeText(mixed.toString())
        val home = home(primary, cipher)
        cipher.decryptFailure = CredentialsUnavailableException(reason = Reason.PERMANENT)

        home.addCamera("Yeni kamera", EufyCamera("192.168.1.41", "user", "password"), "user", "password", null)

        val locked = JSONObject(File(folder.root, "home.json.locked").readText())
        assertFalse(HomeSecrets.hasPlaintextSecrets(locked))
        assertEquals(sealed.getString("secrets"), locked.getString("secrets"))
        assertEquals("current-relay", locked.getJSONArray("tuya").getJSONObject(0).getString("id"))
        val updated = JSONObject(primary.readText())
        assertFalse(HomeSecrets.hasPlaintextSecrets(updated))
        assertEquals("Yeni kamera", updated.getJSONArray("eufy").getJSONObject(0).getString("name"))
    }
}
