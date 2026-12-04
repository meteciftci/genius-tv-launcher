package dev.evim.tv.data.home

import dev.evim.tv.data.CredentialsUnavailableException
import dev.evim.tv.data.SealedFormat
import dev.evim.tv.data.SecretCipher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class HomeSecretsTest {
    private class SoftwareCipher : SecretCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun encrypt(plain: ByteArray): ByteArray = SealedFormat.seal(plain, key)
        override fun decrypt(sealed: ByteArray): ByteArray = SealedFormat.open(sealed, key)
    }

    private fun samplePlain(): JSONObject = JSONObject(
        """
        {
          "tuya": [
            {
              "id": "tuya-1",
              "name": "Salon Lambası",
              "ip": "192.168.1.20",
              "version": "3.4",
              "category": "kg",
              "product_id": "prod123",
              "kind": "RELAY",
              "switch_dp": "1",
              "local_key": "tuya-gizli-anahtar"
            }
          ],
          "dyson": [
            {
              "serial": "ABC-EU-12345678",
              "name": "Hava Temizleyici",
              "product_type": "527K",
              "ip": "192.168.1.30",
              "credential": "dyson-gizli-parola"
            }
          ],
          "eufy": [
            {
              "id": "eufy-1",
              "name": "Giriş Kamerası",
              "ip": "192.168.1.40",
              "did": "EUPRAMA-000123-ABCDE",
              "user": "rtsp-kullanici",
              "password": "rtsp-gizli-parola"
            }
          ]
        }
        """.trimIndent(),
    )

    @Test
    fun sealRemovesCredentialsAndKeepsMetadata() {
        val cipher = SoftwareCipher()
        val plain = samplePlain()

        val sealed = HomeSecrets.seal(plain, cipher)
        val raw = sealed.toString()

        assertFalse(raw.contains("tuya-gizli-anahtar"))
        assertFalse(raw.contains("dyson-gizli-parola"))
        assertFalse(raw.contains("rtsp-kullanici"))
        assertFalse(raw.contains("rtsp-gizli-parola"))

        assertEquals(HomeSecrets.SECRETS_VERSION, sealed.getInt("secrets_version"))
        assertTrue(sealed.getString("secrets").isNotBlank())

        val tuya = sealed.getJSONArray("tuya").getJSONObject(0)
        assertEquals("tuya-1", tuya.getString("id"))
        assertEquals("Salon Lambası", tuya.getString("name"))
        assertEquals("192.168.1.20", tuya.getString("ip"))
        assertEquals("3.4", tuya.getString("version"))
        assertEquals("kg", tuya.getString("category"))
        assertEquals("prod123", tuya.getString("product_id"))
        assertEquals("RELAY", tuya.getString("kind"))
        assertEquals("1", tuya.getString("switch_dp"))
        assertFalse(tuya.has("local_key"))

        val dyson = sealed.getJSONArray("dyson").getJSONObject(0)
        assertEquals("ABC-EU-12345678", dyson.getString("serial"))
        assertEquals("Hava Temizleyici", dyson.getString("name"))
        assertEquals("527K", dyson.getString("product_type"))
        assertEquals("192.168.1.30", dyson.getString("ip"))
        assertFalse(dyson.has("credential"))

        val eufy = sealed.getJSONArray("eufy").getJSONObject(0)
        assertEquals("eufy-1", eufy.getString("id"))
        assertEquals("Giriş Kamerası", eufy.getString("name"))
        assertEquals("192.168.1.40", eufy.getString("ip"))
        assertEquals("EUPRAMA-000123-ABCDE", eufy.getString("did"))
        assertFalse(eufy.has("user"))
        assertFalse(eufy.has("password"))
    }

    @Test
    fun openSealRoundTripMatchesOriginal() {
        val cipher = SoftwareCipher()
        val plain = samplePlain()

        val sealed = HomeSecrets.seal(plain, cipher)
        val opened = HomeSecrets.open(sealed, cipher)

        assertJsonEquals(plain, opened)
        assertFalse(opened.has("secrets"))
        assertFalse(opened.has("secrets_version"))
        assertEquals("tuya-gizli-anahtar", opened.getJSONArray("tuya").getJSONObject(0).getString("local_key"))
        assertEquals("dyson-gizli-parola", opened.getJSONArray("dyson").getJSONObject(0).getString("credential"))
        assertEquals("rtsp-kullanici", opened.getJSONArray("eufy").getJSONObject(0).getString("user"))
        assertEquals("rtsp-gizli-parola", opened.getJSONArray("eufy").getJSONObject(0).getString("password"))
    }

    @Test
    fun sealPreservesCredentialsForAnExistingEmptyDeviceId() {
        val plain = samplePlain()
        plain.getJSONArray("tuya").getJSONObject(0).put("id", "")
        val cipher = SoftwareCipher()

        assertJsonEquals(plain, HomeSecrets.open(HomeSecrets.seal(plain, cipher), cipher))
    }

    @Test
    fun hasPlaintextSecretsDetectsLegacyAndSealed() {
        val cipher = SoftwareCipher()
        val plain = samplePlain()

        assertTrue(HomeSecrets.hasPlaintextSecrets(plain))
        val sealed = HomeSecrets.seal(plain, cipher)
        assertFalse(HomeSecrets.hasPlaintextSecrets(sealed))
        assertFalse(HomeSecrets.hasPlaintextSecrets(JSONObject()))
    }

    @Test
    fun openLegacyPlaintextPassesThrough() {
        val cipher = SoftwareCipher()
        val legacy = samplePlain()

        val opened = HomeSecrets.open(legacy, cipher)

        assertJsonEquals(legacy, opened)
        // Kopya dönmeli; döndürüleni değiştirmek girdiyi etkilememeli
        opened.getJSONArray("tuya").getJSONObject(0).put("name", "Değişti")
        assertEquals("Salon Lambası", legacy.getJSONArray("tuya").getJSONObject(0).getString("name"))
    }

    @Test
    fun openUndecryptableOrInvalidVersionThrows() {
        val sealed = HomeSecrets.seal(samplePlain(), SoftwareCipher())

        // Farklı anahtar
        assertThrows(CredentialsUnavailableException::class.java) {
            HomeSecrets.open(sealed, SoftwareCipher())
        }

        // Bozuk base64
        val badBase64 = JSONObject(sealed.toString()).put("secrets", "%%%bozuk%%%")
        assertThrows(CredentialsUnavailableException::class.java) {
            HomeSecrets.open(badBase64, SoftwareCipher())
        }

        // Bilinmeyen sürüm
        val badVersion = JSONObject(sealed.toString()).put("secrets_version", HomeSecrets.SECRETS_VERSION + 1)
        assertThrows(CredentialsUnavailableException::class.java) {
            HomeSecrets.open(badVersion, SoftwareCipher())
        }

        // Sürüm alanı eksik
        val missingVersion = JSONObject(sealed.toString()).apply { remove("secrets_version") }
        assertThrows(CredentialsUnavailableException::class.java) {
            HomeSecrets.open(missingVersion, SoftwareCipher())
        }
    }

    @Test
    fun sealDoesNotMutateInput() {
        val cipher = SoftwareCipher()
        val plain = samplePlain()
        val before = plain.toString()

        HomeSecrets.seal(plain, cipher)

        assertEquals(before, plain.toString())
    }

    @Test
    fun emptyListsAndEmptyConfigWork() {
        val cipher = SoftwareCipher()

        val empty = JSONObject()
        val sealedEmpty = HomeSecrets.seal(empty, cipher)
        assertFalse(sealedEmpty.has("secrets"))
        assertFalse(HomeSecrets.hasPlaintextSecrets(sealedEmpty))
        assertJsonEquals(empty, HomeSecrets.open(sealedEmpty, cipher))

        val emptyLists = JSONObject("""{"tuya":[],"dyson":[],"eufy":[]}""")
        val sealedLists = HomeSecrets.seal(emptyLists, cipher)
        assertFalse(sealedLists.has("secrets"))
        assertFalse(HomeSecrets.hasPlaintextSecrets(sealedLists))
        assertJsonEquals(emptyLists, HomeSecrets.open(sealedLists, cipher))
    }

    @Test
    fun stripLockedDropsDevicesAndSecretsButKeepsOtherMetadata() {
        val sealed = HomeSecrets.seal(samplePlain().put("note", "meta"), SoftwareCipher())

        val stripped = HomeSecrets.stripLocked(sealed)

        assertFalse(stripped.has("tuya"))
        assertFalse(stripped.has("dyson"))
        assertFalse(stripped.has("eufy"))
        assertFalse(stripped.has("secrets"))
        assertFalse(stripped.has("secrets_version"))
        assertEquals("meta", stripped.getString("note"))
    }

    @Test
    fun sideCopyStripsEveryPlaintextFieldAndPreservesMetadataAndCiphertext() {
        val original = samplePlain().put("note", "meta")
        val sealed = HomeSecrets.seal(original, SoftwareCipher())
        val mixed = JSONObject(original.toString())
            .put("secrets", sealed.getString("secrets"))
            .put("secrets_version", sealed.getInt("secrets_version"))

        val stripped = HomeSecrets.stripPlaintextSecrets(mixed)

        assertFalse(HomeSecrets.hasPlaintextSecrets(stripped))
        assertJsonEquals(sealed, stripped)
        assertTrue(HomeSecrets.hasPlaintextSecrets(mixed))
    }

    @Test
    fun sideCopyAlsoStripsCredentialsFromMalformedDeviceSections() {
        val malformed = JSONObject("""{"tuya":{"id":"relay","local_key":"secret"},"eufy":[[{"id":"camera","user":"u","password":"p"}]]}""")

        val stripped = HomeSecrets.stripPlaintextSecrets(malformed)

        assertJsonEquals(JSONObject("""{"tuya":{"id":"relay"},"eufy":[[{"id":"camera"}]]}"""), stripped)
    }

    private fun assertJsonEquals(expected: JSONObject, actual: JSONObject) {
        assertEquals(expected.keys().asSequence().toSet(), actual.keys().asSequence().toSet())
        for (key in expected.keys()) {
            assertJsonValueEquals(expected.get(key), actual.get(key))
        }
    }

    private fun assertJsonValueEquals(expected: Any?, actual: Any?) {
        when {
            expected is JSONObject && actual is JSONObject -> assertJsonEquals(expected, actual)
            expected is JSONArray && actual is JSONArray -> {
                assertEquals(expected.length(), actual.length())
                for (i in 0 until expected.length()) {
                    assertJsonValueEquals(expected.get(i), actual.get(i))
                }
            }
            else -> assertEquals(expected, actual)
        }
    }
}
