package dev.evim.tv.data.home

import dev.evim.tv.data.CredentialsUnavailableException
import dev.evim.tv.data.SecretCipher
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

/**
 * home.json içindeki cihaz anahtarlarını tek bir şifreli [KEY_SECRETS] alanına ayırır ve geri birleştirir.
 * Hangi alanların gizli olduğu yalnızca burada tanımlıdır.
 */
object HomeSecrets {
    const val SECRETS_VERSION = 1
    private const val KEY_VERSION = "secrets_version"
    private const val KEY_SECRETS = "secrets"

    private data class Spec(val section: String, val idField: String, val secretFields: List<String>)

    private val SPECS = listOf(
        Spec("tuya", "id", listOf("local_key")),
        Spec("dyson", "serial", listOf("credential")),
        Spec("eufy", "id", listOf("user", "password")),
    )

    /** Herhangi bir cihaz kaydında hâlâ düz metin kimlik alanı varsa true. */
    fun hasPlaintextSecrets(json: JSONObject): Boolean = SPECS.any { spec ->
        val array = json.optJSONArray(spec.section) ?: return@any false
        (0 until array.length()).any { i ->
            val entry = array.optJSONObject(i) ?: return@any false
            spec.secretFields.any(entry::has)
        }
    }

    /** Cihazlardaki gizli alanları ayırıp şifreli [KEY_SECRETS] alanına koyar; girdiyi değiştirmez. */
    fun seal(plain: JSONObject, cipher: SecretCipher): JSONObject {
        val copy = JSONObject(plain.toString())
        copy.remove(KEY_SECRETS)
        copy.remove(KEY_VERSION)

        val secretsRoot = JSONObject()
        for (spec in SPECS) {
            val array = copy.optJSONArray(spec.section) ?: continue
            val sectionSecrets = JSONObject()
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val id = entry.optString(spec.idField)
                val entrySecrets = JSONObject()
                for (field in spec.secretFields) {
                    if (entry.has(field)) {
                        val value = entry.remove(field)
                        if (value != null && value != JSONObject.NULL) {
                            entrySecrets.put(field, value)
                        }
                    }
                }
                if (entrySecrets.length() > 0 && id.isNotEmpty()) {
                    sectionSecrets.put(id, entrySecrets)
                }
            }
            if (sectionSecrets.length() > 0) {
                secretsRoot.put(spec.section, sectionSecrets)
            }
        }

        if (secretsRoot.length() > 0) {
            val plainBytes = secretsRoot.toString().toByteArray(Charsets.UTF_8)
            val sealedBytes = try {
                cipher.encrypt(plainBytes)
            } finally {
                plainBytes.fill(0)
            }
            copy.put(KEY_VERSION, SECRETS_VERSION)
            copy.put(KEY_SECRETS, Base64.getEncoder().encodeToString(sealedBytes))
        }
        return copy
    }

    /**
     * Şifreli gizli alanları çözüp cihaz kayıtlarına geri yerleştirir; girdiyi değiştirmez.
     * Eski düz metin ya da cihazsız dosyalarda kopyayı olduğu gibi döner.
     */
    fun open(stored: JSONObject, cipher: SecretCipher): JSONObject {
        val copy = JSONObject(stored.toString())
        val hasSecrets = copy.has(KEY_SECRETS)
        val hasVersion = copy.has(KEY_VERSION)
        if (!hasSecrets && !hasVersion) return copy

        val version = copy.opt(KEY_VERSION) as? Int ?: throw CredentialsUnavailableException()
        if (version != SECRETS_VERSION) throw CredentialsUnavailableException()
        val encoded = copy.opt(KEY_SECRETS) as? String ?: throw CredentialsUnavailableException()
        val sealedBytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (error: IllegalArgumentException) {
            throw CredentialsUnavailableException(error)
        }
        val plainBytes = cipher.decrypt(sealedBytes)
        val secretsRoot = try {
            JSONObject(String(plainBytes, Charsets.UTF_8))
        } catch (error: JSONException) {
            throw CredentialsUnavailableException(error)
        } finally {
            plainBytes.fill(0)
        }

        copy.remove(KEY_SECRETS)
        copy.remove(KEY_VERSION)

        for (spec in SPECS) {
            val array = copy.optJSONArray(spec.section) ?: continue
            val sectionSecrets = secretsRoot.optJSONObject(spec.section) ?: continue
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val id = entry.optString(spec.idField)
                val entrySecrets = sectionSecrets.optJSONObject(id) ?: continue
                for (field in spec.secretFields) {
                    if (entrySecrets.has(field)) {
                        entry.put(field, entrySecrets.get(field))
                    }
                }
            }
        }
        return copy
    }

    /** Anahtar kurtarılamadığında üst veriyi koruyup cihaz listelerini ve kilitli alanı temizler. */
    fun stripLocked(stored: JSONObject): JSONObject {
        val copy = JSONObject(stored.toString())
        copy.remove(KEY_SECRETS)
        copy.remove(KEY_VERSION)
        for (spec in SPECS) copy.remove(spec.section)
        return copy
    }
}
