# Keep line numbers for crash logs.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Protobuf (generated + reflective accessors used by AA / bike frames).
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
  <fields>;
}

# Conscrypt / TLS (AA self-mode).
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**

# ML Kit barcode / CameraX.
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class androidx.camera.** { *; }

# OpenCfMoto entry points + BuildConfig.
-keep class cx.exc.daash.MainActivity { *; }
-keep class cx.exc.daash.** { *; }
