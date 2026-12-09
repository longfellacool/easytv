# Media3, OkHttp, Coil and kotlinx.serialization ship their own consumer rules.
# Easy TV reads JSON as JsonElement (no generated serializers), so nothing extra is needed.

# Nuvio's FFmpeg decoder is called from native code by name.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
