# MelodyFlow ProGuard Rules

# ============================================================
# Gson — keep @SerializedName fields and data classes used as JSON models
# ============================================================
-keepattributes *Annotation*, Signature
-keep class com.melodyflow.app.model.SearchResult { *; }
-keep class com.melodyflow.app.model.SongUrlResponse { *; }
-keep class com.melodyflow.app.model.LyricResponse { *; }
-keep class com.melodyflow.app.model.NeteaseLyricWrapper { *; }
-keep class com.melodyflow.app.model.NeteaseLyricInner { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
# 歌词磁盘缓存模型（util 包，不被下面的 db/data/model keep 覆盖）：
# 2026-09-30 事故——字段被 R8 重命名后 JSON 键失配 → lrc=null → LyricParser.parse(String) NPE
# → loadLyrics 兜成「歌词加载失败」，且坏缓存文件不自愈，单曲永久无词。
-keep class com.melodyflow.app.util.LyricDiskCache$LyricBundle { *; }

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
# ============================================================
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class com.melodyflow.app.db.** { *; }
-keep class com.melodyflow.app.data.** { *; }
-keep class com.melodyflow.app.model.** { *; }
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
