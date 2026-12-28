# ProGuard rules for Rift
# Keep R8 shrinking and optimizations active while preserving readable symbol names (no obfuscation)
-dontobfuscate

-keep class com.dipesht16.riftwalls.data.model.** { *; }
-keep class com.dipesht16.riftwalls.data.repository.** { *; }

# Keep ML Kit Subject Segmentation & ComponentRegistrar dependency injection
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_subject_segmentation.** { *; }
-keep class com.google.firebase.components.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }
-keepnames class * implements com.google.firebase.components.ComponentRegistrar
-dontwarn com.google.mlkit.**
-dontwarn com.google.firebase.components.**

# Keep WorkManager & Room generated Database_Impl classes instantiated via reflection
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class com.dipesht16.riftwalls.data.service.UpdateCheckWorker { *; }

# Keep ONNX Runtime JNI classes & methods
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
