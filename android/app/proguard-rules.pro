# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in the SDK tools proguard-defaults.txt

# Keep kotlinx.serialization classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep any @Serializable annotated class and its serializer
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keepclasseswithmembers class * {
    @kotlinx.serialization.Serializable class *;
}
-keep,includedescriptorclasses class *$$serializer { *; }

# Keep app data classes used with serialization
-keep,includedescriptorclasses class com.synq.data.remote.dto.**$$serializer { *; }
-keepclassmembers class com.synq.data.remote.dto.** {
    *** Companion;
}
-keepclasseswithmembers class com.synq.data.remote.dto.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep app data classes used with serialization
-keep,includedescriptorclasses class com.synq.features.music.data.dto.**$$serializer { *; }
-keepclassmembers class com.synq.features.music.data.dto.** {
    *** Companion;
}
-keepclasseswithmembers class com.synq.features.music.data.dto.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.synq.features.music.jam.**$$serializer { *; }
-keepclassmembers class com.synq.features.music.jam.** {
    *** Companion;
}
-keepclasseswithmembers class com.synq.features.music.jam.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep widget snapshot models used with kotlinx.serialization
-keep,includedescriptorclasses class com.synq.widgets.**$$serializer { *; }
-keepclassmembers class com.synq.widgets.** {
    *** Companion;
}
-keepclasseswithmembers class com.synq.widgets.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Jetpack Glance ActionCallback subclasses instantiated via reflection
-keep class * extends androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# Retrofit & OkHttp
-keepattributes Signature
-keepattributes Exceptions
-keepclassmembers,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}

# Media3 & ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# WorkManager & Hilt Work
-keep class androidx.work.** { *; }
-keep class androidx.hilt.work.** { *; }

# Socket.IO & Engine.IO
-keep class io.socket.** { *; }
-dontwarn io.socket.**

# NewPipe Extractor & Mozilla Rhino
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn org.mozilla.javascript.**
-keep class org.jsoup.** { *; }
