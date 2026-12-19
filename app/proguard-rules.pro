# Keep JNI native bridges
-keep class com.vaanidub.app.ai.asr.WhisperBridge { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class com.github.csukuangfj.piper.phonemize.** { *; }
-keep class com.arthenica.ffmpegkit.** { *; }
-keep class ai.onnxruntime.** { *; }

# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.vaanidub.app.**$$serializer { *; }
-keepclassmembers class com.vaanidub.app.** { *** Companion; }
-keepclasseswithmembers class com.vaanidub.app.** { kotlinx.serialization.KSerializer serializer(...); }

-dontwarn org.apache.commons.compress.**
-dontwarn com.arthenica.ffmpegkit.**
