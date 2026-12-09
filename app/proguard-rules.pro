# Media3, OkHttp, Coil and kotlinx.serialization ship their own consumer rules.
# Easy TV reads JSON as JsonElement (no generated serializers), so nothing extra is needed.

# VLC's engine calls back into its Java classes from native code by name.
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**
