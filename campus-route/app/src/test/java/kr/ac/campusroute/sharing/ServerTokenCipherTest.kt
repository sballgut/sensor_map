package kr.ac.campusroute.sharing

import javax.crypto.KeyGenerator
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class ServerTokenCipherTest {
    private fun key()=KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    @Test fun roundTripUsesNewIvAndDoesNotContainPlaintext() {
        val k=key();val token="dummy-test-token-not-a-credential"
        val a=ServerTokenCipher.encrypt(k,"https://example.test",token)
        val b=ServerTokenCipher.encrypt(k,"https://example.test",token)
        assertNotEquals(a,b);assertFalse(a.contains(token))
        assertEquals(token,ServerTokenCipher.decrypt(k,"https://example.test",a))
    }
    @Test fun otherServerAndOtherKeyCannotReadToken() {
        val k=key();val data=ServerTokenCipher.encrypt(k,"https://one.test","dummy")
        assertThrows(Exception::class.java) {ServerTokenCipher.decrypt(k,"https://two.test",data)}
        assertThrows(Exception::class.java) {ServerTokenCipher.decrypt(key(),"https://one.test",data)}
    }
    @Test fun modifiedCiphertextIsRejected() {
        val k=key();val parts=ServerTokenCipher.encrypt(k,"https://one.test","dummy").split(':')
        val bytes=Base64.getDecoder().decode(parts[1]);bytes[0]=(bytes[0].toInt() xor 1).toByte()
        val damaged=parts[0]+":"+Base64.getEncoder().encodeToString(bytes)
        assertThrows(Exception::class.java) {ServerTokenCipher.decrypt(k,"https://one.test",damaged)}
    }
}
