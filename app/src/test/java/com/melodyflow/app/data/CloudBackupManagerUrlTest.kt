package com.melodyflow.app.data

import org.junit.Assert.assertTrue
import org.junit.Test

class CloudBackupManagerUrlTest {

    @Test
    fun `fetch query url must hit the cloud_backup resource path`() {
        // 回归：曾漏拼 /rest/v1/cloud_backup，导致恢复时查到项目根路径而「没有备份」
        val url = CloudBackupManager.queryUrl("https://x.supabase.co", "人形播放器")
        assertTrue("should contain table path, got $url", url.contains("/rest/v1/cloud_backup"))
        assertTrue(url.contains("display_name=eq."))
        assertTrue(url.contains("select=ciphertext"))
    }

    @Test
    fun `query url percent-encodes chinese display name`() {
        val url = CloudBackupManager.queryUrl("https://x.supabase.co", "人形播放器")
        assertTrue(url.contains("display_name=eq.%E4%BA%BA%E5%BD%A2%E6%92%AD%E6%94%BE%E5%99%A8"))
    }

    @Test
    fun `query url trims surrounding whitespace on display name`() {
        val url = CloudBackupManager.queryUrl("https://x.supabase.co", "  人形播放器  ")
        assertTrue(url.contains("display_name=eq.%E4%BA%BA%E5%BD%A2%E6%92%AD%E6%94%BE%E5%99%A8"))
    }
}