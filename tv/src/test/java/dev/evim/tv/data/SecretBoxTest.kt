package dev.evim.tv.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SecretBoxTest {
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun sealOpenRoundTrip() {
        val key = newKey()
        val plain = "yerel-anahtar-ve-parola-ğüşiöç".toByteArray(Charsets.UTF_8)

        val sealed = SealedFormat.seal(plain, key)
        assertEquals(SealedFormat.VERSION, sealed[0])
        assertArrayEquals(plain, SealedFormat.open(sealed, key))

        val emptySealed = SealedFormat.seal(ByteArray(0), key)
        assertArrayEquals(ByteArray(0), SealedFormat.open(emptySealed, key))
    }

    @Test
    fun randomIvProducesDifferentCiphertext() {
        val key = newKey()
        val plain = "aynı-gizli-metin".toByteArray(Charsets.UTF_8)

        val first = SealedFormat.seal(plain, key)
        val second = SealedFormat.seal(plain, key)

        assertFalse(first.contentEquals(second))
        assertFalse(first.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
        assertArrayEquals(plain, SealedFormat.open(first, key))
        assertArrayEquals(plain, SealedFormat.open(second, key))
    }

    @Test
    fun tamperedByteThrows() {
        val key = newKey()
        val sealed = SealedFormat.seal("gizli-veri".toByteArray(Charsets.UTF_8), key)

        for (index in listOf(0, 1, 12, 13, sealed.lastIndex)) {
            val modified = sealed.copyOf().apply { this[index] = (this[index].toInt() xor 1).toByte() }
            assertThrows(CredentialsUnavailableException::class.java) {
                SealedFormat.open(modified, key)
            }
        }
    }

    @Test
    fun wrongKeyThrows() {
        val sealed = SealedFormat.seal("gizli-veri".toByteArray(Charsets.UTF_8), newKey())

        val error = assertThrows(CredentialsUnavailableException::class.java) {
            SealedFormat.open(sealed, newKey())
        }
        assertEquals(CredentialsUnavailableException.Reason.PERMANENT, error.reason)
    }

    @Test
    fun badVersionAndShortInputThrow() {
        val key = newKey()
        val sealed = SealedFormat.seal("gizli".toByteArray(Charsets.UTF_8), key)

        val wrongVersion = sealed.copyOf().apply { this[0] = (SealedFormat.VERSION + 1).toByte() }
        assertThrows(CredentialsUnavailableException::class.java) { SealedFormat.open(wrongVersion, key) }
        assertThrows(CredentialsUnavailableException::class.java) { SealedFormat.open(ByteArray(0), key) }
        assertThrows(CredentialsUnavailableException::class.java) { SealedFormat.open(byteArrayOf(SealedFormat.VERSION), key) }
        assertThrows(CredentialsUnavailableException::class.java) { SealedFormat.open(sealed.copyOf(28), key) }
    }
}
