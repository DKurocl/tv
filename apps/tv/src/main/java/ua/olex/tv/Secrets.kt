package ua.olex.tv

import android.annotation.SuppressLint
import androidx.core.content.edit
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class Secrets(ctx:Context) {
    private val prefs=ctx.getSharedPreferences("credentials",Context.MODE_PRIVATE)
    private fun key():SecretKey=synchronized(Secrets::class.java){
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        store.getKey(ALIAS,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    @SuppressLint("UseKtx") // The durable commit result must be checked before saving a source.
    fun write(id:String,value:String){
        val cipher=Cipher.getInstance(TRANSFORM).apply{init(Cipher.ENCRYPT_MODE,key());updateAAD(id.toByteArray())}
        val encrypted=cipher.iv+cipher.doFinal(value.toByteArray())
        check(prefs.edit().putString(id,Base64.encodeToString(encrypted,Base64.NO_WRAP)).commit()){ "Could not save credentials." }
    }
    fun read(id:String):String?{
        val encoded=prefs.getString(id,null) ?: return null
        val encrypted=Base64.decode(encoded,Base64.NO_WRAP)
        val cipher=Cipher.getInstance(TRANSFORM).apply{
            init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,encrypted,0,12))
            updateAAD(id.toByteArray())
        }
        return cipher.doFinal(encrypted,12,encrypted.size-12).toString(Charsets.UTF_8)
    }
    /** Whether a value is stored, without decrypting it. */
    fun has(id:String)=prefs.contains(id)
    fun clear(id:String){prefs.edit { remove(id) }}
    companion object{private const val TRANSFORM="AES/GCM/NoPadding";private const val ALIAS="tv.credentials"}
}
