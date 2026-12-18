# Kotlin Multiplatform / Compose Multiplatform ProGuard Rules

# Keep Kotlin Metadata for reflection
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# Keep Kotlin Serialization
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.retro99.**$$serializer { *; }
-keepclassmembers class com.retro99.** {
    *** Companion;
}
-keepclasseswithmembers class com.retro99.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Ktor
-keep class io.ktor.** { *; }
-keepclassmembers class io.ktor.** { *; }
-dontwarn io.ktor.**

# Keep Koin
-keep class org.koin.** { *; }
-keepclassmembers class org.koin.** { *; }
-keep class * extends org.koin.core.module.Module { *; }

# Keep Compose
-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**

# Keep Coil
-keep class coil3.** { *; }
-dontwarn coil3.**

# Keep Firebase
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**

# Keep data classes and API models (adjust package as needed)
-keep class com.retro99.**.model.** { *; }
-keep class com.retro99.**.*ApiModel { *; }
-keep class com.retro99.**.*DomainModel { *; }
-keep class com.retro99.**.*Entity { *; }

# Keep enums
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep Parcelable
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Keep R8 full mode compatibility
-allowaccessmodification
-repackageclasses

# WorkManager loads Room's generated WorkDatabase_Impl by class name. Keep the
# generated no-argument constructor used by Room's reflective factory.
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# PdfiumAndroid ships no consumer rules, and libpdfiumandroid.so looks its classes up by name
# (PdfPasswordException, Size, PdfiumCore's members). R8 removed PdfPasswordException, so every PDF
# import failed with ClassNotFoundException in release (QA-BUG-0356).
# scripts/check-jni-keep.py checks every native library's lookups against R8's output.
-keep class com.shockwave.pdfium.** { *; }

# pdfbox-android (first lines of an own PDF on the setup book card, QA-BUG-2877) refers to an optional JPEG 2000 decoder we do not ship; without these two
# lines R8 stops the release build with "Missing class com.gemalto.jp2.JP2Decoder". Its SecurityHandler and documentinterchange keep rules come in its own consumer file.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Decoder$Options

# Exception class names stay readable in error tracking (PostHog showed mwb and vxa). Names only: classes are still shrunk.
-keepnames class * extends java.lang.Throwable

# Debugging - remove for production if you want smaller APK
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Own voice: sherpa-onnx's JNI library reads these classes' fields and calls their methods by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ReplayOptOutControl reaches the PostHog SDK's private replay queue and its thread by name to drop queued frames on an opt-out
# (QA-BUG-1180), and posthog-kmp's instance (PostHogAndroid.with) through its static getter.
-keepclassmembers class com.posthog.PostHog {
    private ** replayQueue;
    private ** replayExecutor;
    private ** sessionReplayHandler;
}
# The in-memory file list of that queue, emptied on the caller so a flush already running ends after its batch.
-keepclassmembers class com.posthog.android.replay.PostHogReplayQueue {
    private ** innerQueue;
}
-keepclassmembers class com.posthog.internal.PostHogQueue {
    private ** deque;
    private ** dequeLock;
}
# (kept by name too: it is looked up with Class.forName)
-keep class com.posthog.kmp.PostHog_jvmCommonKt {
    public static ** getPostHogInstance();
}
# The replay upload gate (QA-BUG-1180 round 6) swaps the HTTP client inside the SDK's PostHogApi, reached through the config's
# remote config holder.
-keepclassmembers class com.posthog.internal.PostHogRemoteConfig {
    private ** api;
}
-keepclassmembers class com.posthog.internal.PostHogApi {
    private ** client;
}
