package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** ponytail: 云备份核心——AES-GCM/PBKDF2 往返 + 错误密码拒绝。咬合失败即加密链路损坏。 */
class CloudBackupManagerCryptoTest {

    @Test
    fun roundtrip_and_wrong_password() {
        val pwd = "v3ry.secret!密码123"
        val plaintext = """{"netease":{"cookie":"MUSIC_U=x"},"qq":{"uin":"123"}}"""

        val enc = CloudBackupManager.encrypt(plaintext, pwd)
        assertNotNull(enc)

        // 正确密码可还原
        assertEquals(plaintext, CloudBackupManager.decrypt(enc, pwd))

        // 错误密码必须失败（GCM 认证标签失效）
        assertNull(CloudBackupManager.decrypt(enc, "wrong-password"))

        // 每次加密 salt 随机，两次密文不同
        val enc2 = CloudBackupManager.encrypt(plaintext, pwd)
        assertNull("salt 应随机，密文不允许相同", enc2.takeIf { it == enc })
    }
}