# MelodyFlow ProGuard Rules

# ============================================================
# Gson — keep @SerializedName fields and data classes used as JSON models
#
# SIZE(2026-11-17)：原 -keep class com.melodyflow.app.data.** / model.** / db.** 三条全包保留
# 会阻止 R8 裁剪/混淆整个 data/model/db 包（占 dex 大头），实际反射面只有下面这些
# Gson 反序列化目标类（grep fromJson 全仓盘点）：
#   BackupData+5个*Backup（BackupManager）· GitHubRelease/GitHubAsset（UpdateChecker）·
#   LrclibTrack + NeteaseLyricWrapper/Inner/Extras + LyricResponse + SongUrlResponse（MusicApiService）·
#   Song（DailyRecommendCoordinator Array<Song> 往返）· SearchResult（Retrofit converter）。
# 只 keep 这些类；其余 data/model/db 类正常被 R8 裁剪混淆（枚举 valueOf 已有 -keepclassmembers
# 兼底；WebPlayerActivity.toJs() 是手写映射不靠反射）。
# ============================================================
-keepattributes *Annotation*, Signature
-keep class com.melodyflow.app.data.BackupData { *; }
-keep class com.melodyflow.app.data.FavoriteBackup { *; }
-keep class com.melodyflow.app.data.HistoryBackup { *; }
-keep class com.melodyflow.app.data.CalendarEventBackup { *; }
-keep class com.melodyflow.app.data.EventSongBackup { *; }
-keep class com.melodyflow.app.data.DiaryBackup { *; }
-keep class com.melodyflow.app.util.UpdateChecker$GitHubAsset { *; }
-keep class com.melodyflow.app.util.UpdateChecker$GitHubRelease { *; }
-keep class com.melodyflow.app.data.LrclibTrack { *; }
-keep class com.melodyflow.app.data.NeteaseLyricWrapper { *; }
-keep class com.melodyflow.app.data.NeteaseLyricInner { *; }
-keep class com.melodyflow.app.data.NeteaseLyricExtras { *; }
-keep class com.melodyflow.app.data.LyricResponse { *; }
-keep class com.melodyflow.app.data.SongUrlResponse { *; }
-keep class com.melodyflow.app.model.Song { *; }
-keep class com.melodyflow.app.model.SearchResult { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
# 2026-10-29（2.4.0）：删除 -keep class com.melodyflow.app.util.LyricDiskCache$LyricBundle。
# 该模型随歌词磁盘缓存链（LyricDiskCache / LyricParser / LyricLine）一并删除，类已不存在。

# Gson 枚举字段反序列化：EnumTypeAdapter 走 valueOf 反射
-keepclassmembers enum com.melodyflow.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ============================================================
# ACRCloud SDK — keep JNI classes/methods (R8 会剥离被 so 反射调用的类)
# ============================================================
-keep class com.acrcloud.rec.** { *; }
-dontwarn com.acrcloud.rec.**

# ============================================================
# Retrofit — keep interface methods and response wrappers
# ============================================================
-keep,allowobfuscation interface * extends retrofit2.Call
-keepclassmembers,allowshrinking interface * {
    @retrofit2.http.* <methods>;
}

# ============================================================
# Room — keep Entity classes, DAO methods, and generated classes
# SIZE(2026-11-17)：Entity/DAO 由 @Entity/@Dao 注解逐个 keep（Room 本身按注解处理），
# 不再全包 keep —— Room 实现类*Impl 由 R8 从 @Database 关系图可达，无需手工保留。
# ============================================================
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# ============================================================
# Parcelable — keep CREATOR and writeToParcel
# ============================================================
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# ============================================================
# Kotlin & Coroutines
# ============================================================
-dontwarn kotlinx.coroutines.**

# ============================================================
# Glide
# ============================================================
-dontwarn com.bumptech.glide.**
-keep public class * implements com.bumptech.glide.module.GlideModule

# ============================================================
# OkHttp
# ============================================================
-dontwarn okhttp3.**
-dontwarn okio.**

# ============================================================
# Android components — keep ViewBinding-generated classes
# ============================================================
-keepclassmembers class * extends android.app.Service {
    void onServiceConnected(android.content.ComponentName, android.os.IBinder);
}

# ============================================================
# Retrofit 接口防回归（2026-11-23 真机必现崩溃 31506 的根治保险）
# 崩溃根因：QishuiApiService 三方法全仓 0 调用 → R8 全量模式剔除接口方法 →
# Retrofit.create() 反射代理 check-cast 炸 ClassCastException（retrace 定位
# MusicRepository.<init>，noMinify 二分确认混淆相关）。
# 代码层已删死接口；这条规则保证未来任何 @ retrofit2.http 接口方法都不会再被剔除。
# ============================================================
-keep,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
