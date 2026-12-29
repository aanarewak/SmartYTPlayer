# Pertahankan kontrak kelas yang dimuat/dipanggil lewat refleksi (Dynamic DEX module)
-keep class com.scanpro.smartyt.module.** { *; }
-keepclassmembers class com.scanpro.smartyt.module.** { *; }

# Pertahankan helper TLS 1.2 & model data internal
-keep class com.scanpro.smartyt.core.HttpClientProvider$Tls12SocketFactory { *; }
-keep class com.scanpro.smartyt.core.ResolvedStream { *; }
-keep class com.scanpro.smartyt.core.VideoItem { *; }

# Pertahankan konstruktor custom view XML
-keep public class com.scanpro.smartyt.ui.AspectFrameLayout {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Standar Android: stack trace, serializable, dan enum
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Glide 4.x
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
    <init>(...);
}
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
    **[] $VALUES;
    public *;
}

# Redam peringatan dependensi opsional
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.bumptech.glide.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn com.google.errorprone.annotations.**

-keepclassmembers class com.scanpro.smartyt.core.TrustedSsl$CompositeTrustManager {
    public java.util.List checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String);
}

-keep class com.scanpro.smartyt.core.TrustedSsl { *; }
-keep class com.scanpro.smartyt.core.TrustedSsl$** { *; }
