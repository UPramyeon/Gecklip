package io.gecklip.browser

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.Toast
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// All text preferences, including bookmarks and URL lists, are authenticated per field.
// Numeric and boolean preferences contain only settings and indices.
class ProtectedPrefs(private val context: Context, private val backing: SharedPreferences) :
    SharedPreferences by backing {
    private val lock = Any()
    private val cache = mutableMapOf<String, Pair<String, String>>()
    private val locked = mutableSetOf<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val key: SecretKey by lazy {
        val alias = "gecklip.settings.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    private fun warn(name: String, lockKey: Boolean = false) {
        val notify = synchronized(lock) {
            if (lockKey) locked.add(name) else true
        }
        if (notify) {
            mainHandler.post {
                Toast.makeText(context, context.getString(R.string.notice_storage_error), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun getString(name: String, defValue: String?): String? {
        val stored = backing.getString(name, null) ?: return defValue
        synchronized(lock) {
            cache[name]?.let { if (it.first == stored) return it.second }
        }
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size >= 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(name.toByteArray())
            val value = String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
            synchronized(lock) { cache[name] = stored to value }
            value
        } catch (_: Exception) {
            warn(name, lockKey = true)
            defValue
        }
    }

    override fun edit(): SharedPreferences.Editor {
        val writer = backing.edit()
        val stagedPuts = mutableMapOf<String, Pair<String, String>>()
        val stagedRemoves = mutableSetOf<String>()
        var stagedClear = false

        fun flushStage() {
            synchronized(lock) {
                if (stagedClear) {
                    cache.clear()
                    locked.clear()
                }
                for (name in stagedRemoves) {
                    cache.remove(name)
                    locked.remove(name)
                }
                for ((name, entry) in stagedPuts) {
                    cache[name] = entry
                }
            }
        }

        return object : SharedPreferences.Editor by writer {
            override fun apply() {
                writer.apply()
                flushStage()
            }

            override fun commit(): Boolean {
                val ok = writer.commit()
                if (ok) flushStage()
                return ok
            }

            override fun clear(): SharedPreferences.Editor {
                stagedClear = true
                stagedPuts.clear()
                stagedRemoves.clear()
                writer.clear()
                return this
            }

            override fun putString(name: String, value: String?): SharedPreferences.Editor {
                if (value == null) return remove(name)
                synchronized(lock) {
                    if (name in locked) return this
                    val previous = cache[name]
                    if (previous?.second == value && previous.first == backing.getString(name, null)) return this
                }
                try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, key)
                    require(cipher.iv.size == 12)
                    cipher.updateAAD(name.toByteArray())
                    val sealed = Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
                    writer.putString(name, sealed)
                    stagedRemoves.remove(name)
                    stagedPuts[name] = sealed to value
                } catch (_: Exception) {
                    warn(name, lockKey = false)
                }
                return this
            }

            override fun putInt(name: String, value: Int) = apply { writer.putInt(name, value) }
            override fun putLong(name: String, value: Long) = apply { writer.putLong(name, value) }
            override fun putFloat(name: String, value: Float) = apply { writer.putFloat(name, value) }
            override fun putBoolean(name: String, value: Boolean) = apply { writer.putBoolean(name, value) }
            override fun putStringSet(name: String, values: MutableSet<String>?): SharedPreferences.Editor =
                throw UnsupportedOperationException("StringSet is not encrypted in ProtectedPrefs")
            override fun remove(name: String): SharedPreferences.Editor {
                stagedPuts.remove(name)
                stagedRemoves.add(name)
                writer.remove(name)
                return this
            }
        }
    }
}
