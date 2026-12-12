package kr.ac.campusroute.sharing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Opt-in, per-server credentials. The encryption key never leaves Android Keystore. */
class ServerTokenStore(context: Context) {
    private val prefs=context.getSharedPreferences("server_credentials",Context.MODE_PRIVATE)
    private fun scope(server: String)=RouteServerClient(server,"validation-only").base
    private fun id(server: String)=MessageDigest.getInstance("SHA-256").digest(scope(server).toByteArray()).joinToString("") { "%02x".format(it) }
    private fun key(): SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(ALIAS,null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    /** Whether a token is stored for this server. Nothing is decrypted. */
    fun has(server: String): Boolean = prefs.contains(id(server))
    fun load(server: String): String? {
        val encoded=prefs.getString(id(server),null) ?: return null
        return ServerTokenCipher.decrypt(key(),scope(server),encoded)
    }
    fun save(server: String,token: String) {
        RouteServerClient(server,token)
        val encrypted=ServerTokenCipher.encrypt(key(),scope(server),token)
        check(prefs.edit().putString(id(server),encrypted).commit())
    }
    fun delete(server: String) { check(prefs.edit().remove(id(server)).commit()) }
    companion object { private const val ALIAS="campus-route-server-token-v1" }
}
