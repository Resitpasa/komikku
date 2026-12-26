package eu.kanade.tachiyomi.secret

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * KMK --> Gizli Kasa: kimlik doğrulama, otomatik kilit ve şifreli özel depolama.
 */
object SecretVaultManager {
    private const val PREFS_NAME = "secret_vault_prefs"
    private const val KEY_PIN_HASH = "pin_hash"
    private const val KEY_PIN_SALT = "pin_salt"
    private const val KEY_ENABLED = "vault_enabled"
    private const val KEY_AUTO_LOCK_MS = "auto_lock_ms"
    private const val KEYSTORE_ALIAS = "secret_vault_aes_key"
    private const val VAULT_DIR = "secret_vault"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH = 12

    private const val DEFAULT_AUTO_LOCK_MS = 2 * 60 * 1000L

    private val unlockedAt = AtomicLong(0L)

    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
        val vaultDir = File(appContext.filesDir, VAULT_DIR)
        if (!vaultDir.exists()) {
            vaultDir.mkdirs()
        }
        val noMedia = File(vaultDir, ".nomedia")
        if (!noMedia.exists()) {
            noMedia.createNewFile()
        }
    }

    private val prefs: SharedPreferences
        get() = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isVaultEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setVaultEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun hasPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, hashPin(pin, salt))
            .putBoolean(KEY_ENABLED, true)
            .apply()
    }

    fun verifyPin(pin: String): Boolean {
        val saltEncoded = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val expected = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val salt = Base64.decode(saltEncoded, Base64.NO_WRAP)
        return constantTimeEquals(hashPin(pin, salt), expected)
    }

    private fun hashPin(pin: String, salt: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        val bytes = digest.digest(pin.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun getAutoLockMs(): Long = prefs.getLong(KEY_AUTO_LOCK_MS, DEFAULT_AUTO_LOCK_MS)

    fun setAutoLockMs(ms: Long) {
        prefs.edit().putLong(KEY_AUTO_LOCK_MS, ms).apply()
    }

    val isUnlocked: Boolean
        get() {
            val ts = unlockedAt.get()
            return ts != 0L && (System.currentTimeMillis() - ts) < getAutoLockMs()
        }

    fun unlock() {
        unlockedAt.set(System.currentTimeMillis())
    }

    fun touch() {
        if (isUnlocked) {
            unlockedAt.set(System.currentTimeMillis())
        }
    }

    fun lock() {
        unlockedAt.set(0L)
    }

    fun canUseBiometrics(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        return try {
            BiometricManager.from(context).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) {
            false
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
    ) {
        if (!canUseBiometrics(activity)) {
            if (hasPin()) {
                onSuccess()
            } else {
                onFailure()
            }
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onFailure()
            }

            override fun onAuthenticationFailed() {
                // Kullanıcı tekrar deneyebilir; kasa kilitli kalır.
            }
        }
        try {
            BiometricPrompt(activity, executor, callback).authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                    )
                    .build(),
            )
        } catch (_: Exception) {
            onFailure()
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        (keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        keyGen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return keyGen.generateKey()
    }

    fun encrypt(bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(bytes)
        return iv + encrypted
    }

    fun decrypt(payload: ByteArray): ByteArray {
        val iv = payload.copyOfRange(0, IV_LENGTH)
        val cipherText = payload.copyOfRange(IV_LENGTH, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(cipherText)
    }

    fun storageRoot(): File = File(appContext.filesDir, VAULT_DIR).also {
        if (!it.exists()) it.mkdirs()
        File(it, ".nomedia").createNewFile()
    }

    fun obfuscate(vararg parts: Any): String {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { digest.update(it.toString().toByteArray(Charsets.UTF_8)) }
        digest.update(getOrCreateKey().encoded ?: ByteArray(0))
        return Base64.encodeToString(digest.digest(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun pageFile(mangaId: Long, chapterId: Long, pageIndex: Int): File {
        val chapterDir = File(storageRoot(), obfuscate("chapter", mangaId, chapterId))
        if (!chapterDir.exists()) chapterDir.mkdirs()
        return File(chapterDir, "${obfuscate("page", mangaId, chapterId, pageIndex)}.enc")
    }

    fun writePage(mangaId: Long, chapterId: Long, pageIndex: Int, bytes: ByteArray) {
        val file = pageFile(mangaId, chapterId, pageIndex)
        file.writeBytes(encrypt(bytes))
    }

    fun readPage(mangaId: Long, chapterId: Long, pageIndex: Int): ByteArray? {
        val file = pageFile(mangaId, chapterId, pageIndex)
        if (!file.exists()) return null
        return try {
            decrypt(file.readBytes())
        } catch (_: Exception) {
            null
        }
    }

    fun pageCount(mangaId: Long, chapterId: Long): Int {
        val chapterDir = File(storageRoot(), obfuscate("chapter", mangaId, chapterId))
        return chapterDir.listFiles()?.count { it.extension == "enc" } ?: 0
    }

    fun deleteChapter(mangaId: Long, chapterId: Long) {
        val chapterDir = File(storageRoot(), obfuscate("chapter", mangaId, chapterId))
        chapterDir.deleteRecursively()
    }

    fun isSecret(mangaId: Long, chapterId: Long): Boolean {
        val marker = File(storageRoot(), "${obfuscate("secret", mangaId, chapterId)}.mark")
        return marker.exists()
    }

    fun markSecret(mangaId: Long, chapterId: Long, secret: Boolean) {
        val marker = File(storageRoot(), "${obfuscate("secret", mangaId, chapterId)}.mark")
        if (secret) marker.createNewFile() else marker.delete()
    }

    fun secretBaseName(vararg parts: Any): String = obfuscate("name", *parts)

    fun randomToken(): String = abs(SecureRandom().nextInt()).toString(36)
}
// KMK <--
