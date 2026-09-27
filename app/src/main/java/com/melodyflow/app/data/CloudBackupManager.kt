package com.melodyflow.app.data

import android.content.Context
import android.os.Build
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 云备份：加密 + 解密 + Supabase PostgREST 上传/下载。
 *
 * 数据链路：明文 cookies/收藏等 → AES-GCM 加密后 base64 → Supabase（按 display_name 定位）。
 * 密钥种子 = 用户备份密码，PBKDF2 派生，云端仅存密文，服务器/开发者无从解密。
 * 密码是否正确由 AES-GCM 认证标签天然校验（错密码会解密失败）。
 */
object CloudBackupManager {
    private const val PBKDF2_ITER = 120_000
    private const val KEY_LEN = 256
    private const val SALT_LEN = 16
    private const val IV_LEN = 12 // AES-GCM 推荐 96-bit IV
    private const val TABLE = "cloud_backup"

    private val client by lazy { OkHttpClient.Builder().build() }
    private val random = SecureRandom()

    // ---------- 加密原语 ----------

    private fun deriveKey(password: String, salt: ByteArray): SecretKey {
        // ponytail: PBKDF2WithHmacSHA256 需 API 26+，低版本回退 SHA1
        val algo =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "PBKDF2WithHmacSHA256"
            else "PBKDF2WithHmacSHA1"
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITER, KEY_LEN)
        val raw = SecretKeyFactory.getInstance(algo).generateSecret(spec).encoded
        // 派生结果是 raw key bytes，需包装成 AES key（否则 AES Cipher 报 Wrong algorithm）
        return SecretKeySpec(raw, "AES")
    }

    /** 加密明文 → base64(iv + salt + ciphertext)。 */
    fun encrypt(plaintext: String, password: String): String {
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val out = ByteArray(iv.size + salt.size + ct.size)
        System.arraycopy(iv, 0, out, 0, iv.size)
        System.arraycopy(salt, 0, out, iv.size, salt.size)
        System.arraycopy(ct, 0, out, iv.size + salt.size, ct.size)
        // 用 Okio ByteString，Android/JVM 双端可用（避免 android.util.Base64 无法单测）
        return out.toByteString().base64()
    }

    /** 解密；密码错误返回 null（GCM 认证失败）。 */
    fun decrypt(payload: String, password: String): String? {
        return try {
            val raw = payload.decodeBase64()?.toByteArray() ?: return null
            if (raw.size < IV_LEN + SALT_LEN) return null
            val iv = raw.copyOfRange(0, IV_LEN)
            val salt = raw.copyOfRange(IV_LEN, IV_LEN + SALT_LEN)
            val ct = raw.copyOfRange(IV_LEN + SALT_LEN, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            null // 密码错误 / 数据被篡改：解密失败即判为无效
        }
    }

    // ---------- Supabase PostgREST ----------

    // ponytail: 云备份专用独立项目，与「一起听歌」解耦。优先 BuildConfig，留空回退设置页手填覆盖。
    private const val PREFS_NAME = "cloud_backup"
    private const val KEY_URL = "supabase_url"
    private const val KEY_ANON = "supabase_anon_key"

    private fun baseUrl(ctx: Context): String {
        val builtIn = com.melodyflow.app.BuildConfig.CLOUD_BACKUP_URL.trim()
        if (builtIn.isNotBlank()) return builtIn.trimEnd('/')
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return (prefs.getString(KEY_URL, "") ?: "").trimEnd('/')
    }

    private fun anonKey(ctx: Context): String {
        val builtIn = com.melodyflow.app.BuildConfig.CLOUD_BACKUP_ANON_KEY.trim()
        if (builtIn.isNotBlank()) return builtIn
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ANON, "") ?: ""
    }

    private fun authHeaders(ctx: Context) = arrayOf(
        "apikey" to anonKey(ctx),
        "Authorization" to "Bearer ${anonKey(ctx)}"
    )

    /** 下载指定名称的密文行；不存在返回 null。 */
    @Throws(Exception::class)
    suspend fun fetchCiphertext(ctx: Context, displayName: String): String? =
        withContext(Dispatchers.IO) {
            val url = queryUrl(baseUrl(ctx), displayName).toHttpUrlOrNull() ?: return@withContext null
            val req = Request.Builder()
                .url(url)
                .apply { authHeaders(ctx).forEach { (k, v) -> header(k, v) } }
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext null // 行不存在或网络失败，按「无备份」处理
                }
                val body = resp.body?.string() ?: return@withContext null
                val arr = JsonParser.parseString(body).asJsonArray
                if (arr.size() == 0) null else arr[0].asJsonObject.get("ciphertext")?.asString
            }
        }

    /**
     * 纯函数构造查询 URL，供单测锁定路径，避免再出现「只拼了主机、漏掉 /rest/v1/cloud_backup」。
     */
    internal fun queryUrl(base: String, displayName: String): String {
        val u = base.toHttpUrlOrNull() ?: return ""
        return u.newBuilder()
            .addPathSegments("rest/v1/$TABLE")
            .addQueryParameter("display_name", "eq.${displayName.trim()}")
            .addQueryParameter("select", "ciphertext")
            .build().toString()
    }

    /** 上传/覆盖指定名称的密文行。 */
    @Throws(Exception::class)
    suspend fun pushCiphertext(ctx: Context, displayName: String, ciphertext: String) =
        withContext(Dispatchers.IO) {
            val url = baseUrl(ctx) + "/rest/v1/" + TABLE
            // ponytail: 不用 java.time（API26+ 才有），用 SimpleDateFormat(UTC) 保持 minSdk21 兼容
            val utc = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            val body = JsonObject().apply {
                addProperty("display_name", displayName.trim())
                addProperty("ciphertext", ciphertext)
                addProperty("updated_at", utc.format(java.util.Date()))
                addProperty("app_version", com.melodyflow.app.BuildConfig.VERSION_NAME)
            }.toString()
            val req = Request.Builder()
                .url(url)
                .apply { authHeaders(ctx).forEach { (k, v) -> header(k, v) } }
                .header("Content-Type", "application/json")
                .header("Prefer", "resolution=merge-duplicates")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw Exception("upload failed HTTP ${resp.code}: ${resp.body?.string()}")
                }
            }
        }
}