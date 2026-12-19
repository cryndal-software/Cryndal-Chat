# Cryndal Chat R8 / ProGuard rules (keeps APK compact while protecting reflection-based APIs)

-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

# Room entities & generated DAOs
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# OkHttp / WebSocket optional runtime references
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Cryndal local models & crypto
-keep class com.cryndal.chat.data.local.** { *; }
-keep class com.cryndal.chat.p2p.** { *; }
-keep class com.cryndal.chat.update.** { *; }
