# GKD Rule Studio R8 / ProGuard 规则
# 保留崩溃堆栈文件名与行号，便于用户反馈与诊断排查
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 1. WebView 经典壳 JS Bridge（@JavascriptInterface 供前端按方法名反射调用，严禁混淆/裁剪）
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*
-keep class com.gkdrulebuilder.android.MainActivity$* {
    @android.webkit.JavascriptInterface <methods>;
}

# 2. kotlinx.serialization 注解类与伴生序列化器（兜底防 R8 激进优化误删）
-keepattributes Signature, InnerClasses, EnclosingMethod
-keep,includedescriptorclasses class com.gkdrulebuilder.android.**$$serializer { *; }
-keepclassmembers class com.gkdrulebuilder.android.** {
    *** Companion;
}
-keepclasseswithmembers class com.gkdrulebuilder.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.gkdrulebuilder.android.** { *; }

# 3. 固定保留 Android 组件与 FileProvider
-keep public class com.gkdrulebuilder.android.ApkFileProvider { *; }
-keep public class com.gkdrulebuilder.android.MainActivity { *; }
-keep public class com.gkdrulebuilder.android.nativeui.NativeStudioActivity { *; }

# 4. 避免 Coroutines 调试探测告警
-dontwarn kotlinx.coroutines.debug.**
-dontwarn kotlin.js.**
