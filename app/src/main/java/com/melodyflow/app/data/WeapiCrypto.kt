package com.melodyflow.app.data

import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * ponytail: 网易云音乐 weapi 加密——直接调用 music.163.com 绕过 163api 代理风控。
 * 算法来自 NeteaseCloudMusicApi 项目的 crypto.js：双重 AES-128-CBC + 原始 RSA 模幂。
 * 天花板：网易云更换密钥时需同步更新常量。升级路径：监控 NeteaseCloudMusicApi 仓库变更。
 */
object WeapiCrypto {

    private const val NONCE = "0CoJUm6Qyw8W8jud"
    private const val IV = "0102030405060708"
    private const val PUB_KEY = "010001"
    private const val MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private val CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray()

    private val secureRandom = SecureRandom()
    private val ivSpec = IvParameterSpec(IV.toByteArray(Charsets.UTF_8))

    private fun aesEncrypt(data: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), ivSpec)
        val encrypted = cipher.doFinal(data.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    private fun randomKey(): String {
        return CharArray(16) { CHARS[secureRandom.nextInt(CHARS.size)] }.concatToString()
    }

    private fun rsaEncrypt(text: String): String {
        val reversed = text.reversed()
        val hex = reversed.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        val a = BigInteger(hex, 16)
        val e = BigInteger(PUB_KEY, 16)
        val n = BigInteger(MODULUS, 16)
        val result = a.modPow(e, n)
        return result.toString(16).padStart(256, '0').takeLast(256)
    }

    /** Encrypt params dict for weapi request. Returns (params, encSecKey). */
    fun encrypt(jsonParams: String): Pair<String, String> {
        val firstPass = aesEncrypt(jsonParams, NONCE)
        val secKey = randomKey()
        val params = aesEncrypt(firstPass, secKey)
        val encSecKey = rsaEncrypt(secKey)
        return params to encSecKey
    }

    /** Build form body for OkHttp POST to weapi endpoint. */
    fun buildFormBody(jsonParams: String): okhttp3.FormBody {
        val (params, encSecKey) = encrypt(jsonParams)
        return okhttp3.FormBody.Builder()
            .add("params", params)
            .add("encSecKey", encSecKey)
            .build()
    }
}
