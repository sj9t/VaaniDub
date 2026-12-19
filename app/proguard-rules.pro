# Keep JNI native bridges and callbacks
-keep class com.vaanidub.app.ai.asr.WhisperBridge { *; }
-keep class com.vaanidub.app.ai.asr.WhisperBridge$* { *; }
-keep class * implements com.vaanidub.app.ai.asr.WhisperBridge$ProgressCallback { *; }
-keepclassmembers class * implements com.vaanidub.app.ai.asr.WhisperBridge$ProgressCallback {
    public void onProgress(int);
}

# Keep Sherpa-ONNX (fields read & classes instantiated via JNI)
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }

# Keep Piper phonemizer (classes & methods called via JNI)
-keep class com.github.csukuangfj.piper.phonemize.** { *; }
-keepclassmembers class com.github.csukuangfj.piper.phonemize.** { *; }

# Keep FFmpeg-Kit and ONNX Runtime
-keep class com.arthenica.ffmpegkit.** { *; }
-keep class ai.onnxruntime.** { *; }

# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.vaanidub.app.**$$serializer { *; }
-keepclassmembers class com.vaanidub.app.** { *** Companion; }
-keepclasseswithmembers class com.vaanidub.app.** { kotlinx.serialization.KSerializer serializer(...); }

-dontwarn org.apache.commons.compress.**
-dontwarn com.arthenica.ffmpegkit.**
