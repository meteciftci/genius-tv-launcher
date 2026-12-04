package dev.evim.tv.data

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import dev.evim.tv.data.CredentialsUnavailableException.Reason
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableEntryException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/** Saklı kimlik bilgileri çözülemediğinde aktarılır; nedeni güvenli kurtarma yolunu belirler. */
class CredentialsUnavailableException(
    cause: Throwable? = null,
    val reason: Reason = Reason.INVALID_FORMAT,
) : Exception(cause) {
    enum class Reason { PERMANENT, TEMPORARY, INVALID_FORMAT }
}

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
            throw error.asCredentialsUnavailable()
        } catch (error: IllegalArgumentException) {
            throw CredentialsUnavailableException(error)
        } catch (error: ProviderException) {
            throw error.asCredentialsUnavailable()
        }
    }
}

private inline fun <reified T : Throwable> Throwable.hasCause(): Boolean =
    generateSequence(this) { it.cause }.any { it is T }

private fun Exception.asCredentialsUnavailable(): CredentialsUnavailableException =
    CredentialsUnavailableException(this, if (hasCause<AEADBadTagException>()) Reason.PERMANENT else Reason.TEMPORARY)

/**
 * Android Keystore içindeki dışa aktarılamaz AES-256-GCM anahtarıyla şifreler ve çözer.
 * Çözme yolunda anahtar yoksa ya da bozulmuşsa yeni anahtar üretilmez, [CredentialsUnavailableException] fırlatılır.
 */
class KeystoreCipher(private val alias: String) : SecretCipher {

    override fun encrypt(plain: ByteArray): ByteArray = encrypt(plain, allowKeyReplacement = true)

    internal fun encrypt(plain: ByteArray, allowKeyReplacement: Boolean): ByteArray = synchronized(lock) {
        val store = keyStore()
        var existingKey = false
        try {
            val key = store.readKey()
            if (key != null) {
                existingKey = true
                return@synchronized SealedFormat.seal(plain, key)
            }
        } catch (error: Exception) {
            val unusable = error is ProviderException || error is KeyStoreException ||
                error is UnrecoverableEntryException || error is InvalidKeyException
            if (!allowKeyReplacement || !unusable || (!existingKey && !store.containsAlias(alias))) throw error
            store.deleteEntry(alias)
            return@synchronized SealedFormat.seal(plain, createKey())
        }
        if (!allowKeyReplacement) throw missingKey(store, confirmLegacy = false)
        if (usesLegacyKeystore && !store.confirmAliasMissing()) {
            throw CredentialsUnavailableException(reason = Reason.TEMPORARY)
        }
        SealedFormat.seal(plain, createKey())
    }

    override fun decrypt(sealed: ByteArray): ByteArray = synchronized(lock) {
        try {
            decryptOnce(sealed, confirmLegacy = false)
        } catch (error: CredentialsUnavailableException) {
            if (error.reason != Reason.TEMPORARY) throw error
            Thread.sleep(RETRY_DELAY_MS)
            decryptOnce(sealed, confirmLegacy = true)
        }
    }

    private fun decryptOnce(sealed: ByteArray, confirmLegacy: Boolean): ByteArray = try {
        val store = keyStore()
        val key = store.readKey() ?: throw missingKey(store, confirmLegacy)
        SealedFormat.open(sealed, key)
    } catch (error: Exception) {
        if (error.hasCause<KeyPermanentlyInvalidatedException>()) {
            throw CredentialsUnavailableException(error, Reason.PERMANENT)
        }
        if (error is GeneralSecurityException || error is ProviderException || error is IOException) {
            throw error.asCredentialsUnavailable()
        }
        throw error
    }

    private fun missingKey(store: KeyStore, confirmLegacy: Boolean): CredentialsUnavailableException {
        val missing = !usesLegacyKeystore || confirmLegacy && store.confirmAliasMissing()
        return CredentialsUnavailableException(reason = if (missing) Reason.PERMANENT else Reason.TEMPORARY)
    }

    private fun KeyStore.readKey(): SecretKey? {
        val key = getKey(alias, null) ?: return null
        return key as? SecretKey ?: throw UnrecoverableKeyException()
    }

    // Eski Keystore, hizmete erişemediğinde de boş liste dönebilir. Geçici anahtar listenin okunabildiğini doğrular.
    private fun KeyStore.confirmAliasMissing(): Boolean {
        val knownAliases = aliases().toList()
        if (knownAliases.isNotEmpty()) return alias !in knownAliases

        val probeAlias = "$alias-availability-check"
        try {
            createKey(probeAlias)
            val checkedAliases = aliases().toList()
            return probeAlias in checkedAliases && alias !in checkedAliases
        } finally {
            runCatching { deleteEntry(probeAlias) }
        }
    }

    private val usesLegacyKeystore get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

    private fun createKey(keyAlias: String = alias): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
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

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val KEY_BITS = 256
        const val RETRY_DELAY_MS = 50L
        val lock = Any()
    }
}
