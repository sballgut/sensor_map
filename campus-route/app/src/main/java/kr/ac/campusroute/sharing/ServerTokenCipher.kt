package kr.ac.campusroute.sharing

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Authenticated encryption: server identity is authenticated but not stored as plaintext token data. */
object ServerTokenCipher {
    fun encrypt(key: SecretKey,server: String,token: String): String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key);cipher.updateAAD(server.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(cipher.iv)+":"+Base64.getEncoder().encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)))
    }
    fun decrypt(key: SecretKey,server: String,encoded: String): String {
        val parts=encoded.split(':');require(parts.size==2)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])))
        cipher.updateAAD(server.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(Base64.getDecoder().decode(parts[1])),Charsets.UTF_8)
    }
}
