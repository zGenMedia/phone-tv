# Phone TV uses no reflection of its own. Media3 ships its own consumer rules.
# Keep line numbers so crash reports from users stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# The software audio decoder is found by name (Media3 looks it up when the player is built)
# and its native half calls back into these classes by name too. Renaming either breaks sound.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class androidx.media3.decoder.** { native <methods>; }

# The torrent engine's native half calls back into these by name.
-keep class org.libtorrent4j.** { *; }

# The software picture decoder is called from native code by name.
-keep class io.github.anilbeesetti.nextlib.media3ext.ffdecoder.** { *; }
-keep class androidx.media3.decoder.VideoDecoderOutputBuffer { *; }
-dontwarn io.github.anilbeesetti.nextlib.**

# The second engine's native half (a plug-in) calls back into this class by name.
-keep class dev.jdtech.mpv.** { *; }

# The on-device setup (site edition): found by name from SelfSetup, and its library reads classes by name too.
-keep class com.zgenmedia.tvhome.AdbLink { *; }
-keep class io.github.muntashirakon.adb.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn javax.naming.**
-dontwarn android.sun.**
-dontwarn sun.**
