# Preserve line numbers for crash logs
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,*Annotation*

# App entry points & components
-keep public class com.smsagent.MainActivity
-keep public class com.smsagent.ScriptEditorActivity
-keep public class com.smsagent.keepalive.KeepAliveService
-keep public class com.smsagent.keepalive.BootReceiver
-keep public class com.smsagent.notification.AppNotificationListenerService
-keep public class com.smsagent.sms.SmsReceivedReceiver

# Custom Views inflated from XML
-keep class com.smsagent.ui.** { *; }
-keep class com.example.liquidglass.** { *; }

# Room database & generated impls
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.smsagent.data.** { *; }
-dontwarn androidx.room.**

# WorkManager Workers instantiated via reflection
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.smsagent.worker.** { *; }

# Mozilla Rhino 1.8.1 (uses reflection for JS engine internals & safe standard objects)
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn java.lang.management.**
-dontwarn javax.script.**
-dontwarn javax.xml.**
-dontwarn org.w3c.dom.**
-dontwarn org.xml.sax.**
-dontwarn java.beans.**

# OkHttp 5 / Okio optional platform dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn kotlin.**
-dontwarn kotlinx.coroutines.**
