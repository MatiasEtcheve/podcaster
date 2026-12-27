## NewPipeExtractor & Rhino JS engine
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.schabi.newpipe.extractor.timeago.generated.** { *; }

## Protobuf & Gson used by NewPipeExtractor
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.protobuf.**
-keepattributes Signature, *Annotation*

## OkHttp / Conscrypt / JSR305 optional classes
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
