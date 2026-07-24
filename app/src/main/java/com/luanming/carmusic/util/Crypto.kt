package com.luanming.carmusic.util

import android.util.Base64
import org.json.JSONObject
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * 网易云 weapi 请求加密（与网页端一致）。
 * 全部常量来自社区逆向结果，已被多个权威来源交叉核对：
 *   NONCE  = 0CoJUm6Qyw8W8jud
 *   IV     = 0102030405060708
 *   PUBKEY = 010001
 *   MODULUS = 下方 256 位十六进制（RSA 公钥模数）
 *
 * 流程：明文 -> AES(NONCE) -> base64 -> AES(随机secKey) -> base64 得到 params；
 *       随机 secKey 反转后 RSA 加密得到 encSecKey。
 */
object Crypto {

    private const val MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private const val NONCE = "0CoJUm6Qyw8W8jud"
    private const val PUBKEY = "010001"
    private const val IV = "0102030405060708"
    private const val SECKEY_CHARS =
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    data class WeapiResult(val params: String, val encSecKey: String)

    /** 对 JSON 文本做 weapi 加密 */
    fun weapi(jsonText: String): WeapiResult {
        val secKey = createSecretKey(16)
        val encText = aesEncrypt(aesEncrypt(jsonText, NONCE), secKey)
        return WeapiResult(encText, rsaEncrypt(secKey))
    }

    /** 对 Map 做 weapi 加密（自动序列化为 JSON） */
    fun weapi(obj: Map<String, Any>): WeapiResult = weapi(JSONObject(obj).toString())

    private fun aesEncrypt(plainText: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(IV.toByteArray(Charsets.UTF_8))
        )
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun createSecretKey(size: Int): String {
        val sb = StringBuilder()
        val rnd = Random.Default
        repeat(size) { sb.append(SECKEY_CHARS[rnd.nextInt(SECKEY_CHARS.length)]) }
        return sb.toString()
    }

    private fun rsaEncrypt(text: String): String {
        val reversed = text.reversed()
        val hex = reversed.toByteArray(Charsets.US_ASCII)
            .joinToString("") { "%02x".format(it) }
        val bi = BigInteger(hex, 16)
        val e = BigInteger(PUBKEY, 16)
        val m = BigInteger(MODULUS, 16)
        val result = bi.modPow(e, m)
        return result.toString(16).padStart(256, '0')
    }

    /** 登录密码需用 MD5（小写十六进制）后再走 weapi */
    fun md5Hex(s: String): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        val bytes = md.digest(s.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
