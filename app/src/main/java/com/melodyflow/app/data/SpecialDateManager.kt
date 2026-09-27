package com.melodyflow.app.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.Calendar

/**
 * 特殊日期管理器（生日特别版 v1.7.0）。
 *
 * 持久化用户的生日与纪念日，在首页问候语中优先展示特殊祝福。
 * 内置中国法定节假日，自动识别触发祝福。
 * - 每年 9 月 1 日：开发者生日 → 固定祝福（悠音流生日特别版）
 * - 用户生日：用户设定的生日当天
 * - 中国法定节假日：自动识别
 * - 用户纪念日：用户设定的任意特殊日期
 */
object SpecialDateManager {
    private const val TAG = "SpecialDateMgr"
    private const val PREFS = "special_dates"
    private const val KEY_BIRTHDAY = "user_birthday"   // "MM-dd"
    private const val KEY_MEMORIALS = "user_memorials"  // JSON array of Memorial

    private var prefs: SharedPreferences? = null

    data class Memorial(val name: String, val date: String) // date: "MM-dd"

    // ponytail: 固定公历法定节假日，每年不变
    private val FIXED_HOLIDAYS = mapOf(
        "01-01" to "元旦",
        "05-01" to "劳动节",
        "10-01" to "国庆节",
        "10-02" to "国庆节",
        "10-03" to "国庆节",
        "04-04" to "清明节",
        "04-05" to "清明节"
    )

    // ponytail: 农历节日（2026 年近似公历日期）——每年元宵后更新一次即可。
    // 升级路径：可接入 lunar-date 库自动计算，但单次依赖不值得。
    private val LUNAR_HOLIDAYS_2026 = mapOf(
        "02-16" to "除夕",
        "02-17" to "春节",
        "02-18" to "春节",
        "06-19" to "端午节",
        "09-27" to "中秋节"
    )

    private val HOLIDAY_GREETINGS = mapOf(
        "元旦" to "🎉 元旦快乐！新的一年，让悠音流陪你开启美好音乐之旅！",
        "春节" to "🧧 春节快乐！愿你在新的一年里，好歌常伴，喜乐安康！",
        "除夕" to "🧧 除夕快乐！辞旧迎新，今晚的好音乐陪你守岁！",
        "清明节" to "🌿 清明时节，愿音乐抚慰心灵，珍惜当下美好时光。",
        "劳动节" to "💪 劳动节快乐！辛勤工作的你，值得一首好歌犒劳自己！",
        "端午节" to "🍙 端午安康！愿音乐与粽香陪伴你的美好假期！",
        "中秋节" to "🌙 中秋快乐！月圆人团圆，愿好音乐温暖你的心！",
        "国庆节" to "🇨🇳 国庆快乐！愿祖国繁荣昌盛，愿你的假期好歌不断！"
    )

    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    // ── 生日 ──
    fun setBirthday(mmdd: String) { prefs?.edit()?.putString(KEY_BIRTHDAY, mmdd)?.apply() }
    fun getBirthday(): String? = prefs?.getString(KEY_BIRTHDAY, null)

    // ── 纪念日 ──
    fun getMemorials(): List<Memorial> {
        val json = prefs?.getString(KEY_MEMORIALS, null) ?: return emptyList()
        return try {
            Gson().fromJson(json, object : TypeToken<List<Memorial>>() {}.type)
        } catch (_: Exception) { emptyList() }
    }
    fun addMemorial(m: Memorial) {
        val list = getMemorials().toMutableList()
        list.add(m)
        prefs?.edit()?.putString(KEY_MEMORIALS, Gson().toJson(list))?.apply()
    }
    fun removeMemorial(index: Int) {
        val list = getMemorials().toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            prefs?.edit()?.putString(KEY_MEMORIALS, Gson().toJson(list))?.apply()
        }
    }

    /** 查询今日是否为法定节假日。返回 (节日名, 祝福文案) 或 null。 */
    private fun todayHoliday(): Pair<String, String>? {
        val cal = Calendar.getInstance()
        val today = String.format("%02d-%02d", cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

        // 固定公历节假日
        FIXED_HOLIDAYS[today]?.let { name ->
            val greeting = HOLIDAY_GREETINGS[name] ?: "$name 快乐！"
            return name to greeting
        }

        // 农历节假日（当前年份）
        LUNAR_HOLIDAYS_2026[today]?.let { name ->
            val greeting = HOLIDAY_GREETINGS[name] ?: "$name 快乐！"
            return name to greeting
        }

        return null
    }

    // ── 查询 ──
    /** 今日是否为特殊日期。返回 (类型, 祝福文案) 或 null。 */
    fun todayGreeting(): Pair<String, String>? {
        val cal = Calendar.getInstance()
        val today = String.format("%02d-%02d", cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

        // 优先级 1：开发者生日（9 月 1 日）——v1.7.0 生日特别版
        if (today == "09-01") {
            return "birthday_dev" to "🎂 生日快乐！今天是悠音流开发者生日，v1.7.0 生日特别版与你相伴！"
        }

        // 优先级 2：用户生日
        val bd = getBirthday()
        if (today == bd) {
            return "birthday_user" to "🎂 生日快乐！愿美好音乐伴你每一天！"
        }

        // 优先级 3：法定节假日
        todayHoliday()?.let { return "holiday" to it.second }

        // 优先级 4：纪念日
        getMemorials().forEach { m ->
            if (today == m.date) {
                return "memorial" to "🎉 纪念日快乐！${m.name}，今天值得被记住！"
            }
        }

        return null
    }
}