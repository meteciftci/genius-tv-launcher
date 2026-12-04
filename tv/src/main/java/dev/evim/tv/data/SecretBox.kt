package dev.evim.tv.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/** Saklı kimlik bilgileri çözülemediğinde fırlatılır (anahtar kaybolmuş, geçersiz ya da veri bozulmuş). */
class CredentialsUnavailableException(cause: Throwable? = null) : Exception(cause)

internal const val HOME_KEY_ALIAS = "genius-home-credentials"
internal const val ADB_KEY_ALIAS = "genius-adb-key"

/**
 * Verilen AES anahtarıyla veriyi sürüm (1 bayt) + rastgele IV (12 bayt) + AES-GCM şifreli metin (128 bit etiket)
 * biçiminde paketler ve açar. Android bağımlılığı olmadığı için JVM birim testlerinde doğrudan çalışır.
 */
object SealedFormat {
    const val VERSION: Byte = 1
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val MIN_BYTES = 1 + IV_BYTES + TAG_BYTES

    fun seal(plain: ByteArray, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        check(iv != null && iv.size == IV_BYTES) { "Beklenmeyen GCM IV boyutu" }
        cipher.updateAAD(byteArrayOf(VERSION))
        val ciphertext = cipher.doFinal(plain)
        return ByteArray(1 + IV_BYTES + ciphertext.size).apply {
            this[0] = VERSION
            iv.copyInto(this, destinationOffset = 1)
            ciphertext.copyInto(this, destinationOffset = 1 + IV_BYTES)
        }
    }

    fun open(sealed: ByteArray, key: SecretKey): ByteArray {
        if (sealed.size < MIN_BYTES || sealed[0] != VERSION) throw CredentialsUnavailableException()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 1, IV_BYTES))
            cipher.updateAAD(byteArrayOf(VERSION))
            cipher.doFinal(sealed, 1 + IV_BYTES, sealed.size - 1 - IV_BYTES)
        } catch (error: GeneralSecurityException) {
            throw CredentialsUnavailableException(error)
        } catch (error: IllegalArgumentException) {
            throw CredentialsUnavailableException(error)
        } catch (error: ProviderException) {
            throw CredentialsUnavailableException(error)
        }
    }
}

/**
 * Android Keystore içindeki dışa aktarılamaz AES-256-GCM anahtarıyla şifreler ve çözer.
 * Çözme yolunda anahtar yoksa ya da bozulmuşsa yeni anahtar üretilmez, [CredentialsUnavailableException] fırlatılır.
 */
class KeystoreCipher(private val alias: String) : SecretCipher {

    override fun encrypt(plain: ByteArray): ByteArray = synchronized(lock) {
        val key = getOrCreateKey()
        try {
            SealedFormat.seal(plain, key)
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteKey()
            SealedFormat.seal(plain, createKey())
        } catch (error: InvalidKeyException) {
            if (error.cause is KeyPermanentlyInvalidatedException) {
                deleteKey()
                SealedFormat.seal(plain, createKey())
            } else {
                throw error
            }
        }
    }

    override fun decrypt(sealed: ByteArray): ByteArray = synchronized(lock) {
        val key = try {
            loadKey()
        } catch (error: Exception) {
            throw CredentialsUnavailableException(error)
        } ?: throw CredentialsUnavailableException()
        SealedFormat.open(sealed, key)
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = try {
            loadKey()
        } catch (_: UnrecoverableKeyException) {
            deleteKey()
            null
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteKey()
            null
        }
        return existing ?: createKey()
    }

    private fun loadKey(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun deleteKey() {
        runCatching {
            val store = keyStore()
            if (store.containsAlias(alias)) store.deleteEntry(alias)
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val KEY_BITS = 256
        val lock = Any()
    }
}
