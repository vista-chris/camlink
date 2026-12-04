# CamLink R8 rules.

# WebRTC is called from native code and uses reflection/JNI.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
-keepclasseswithmembernames class * {
    native <methods>;
}

# NDI JNI bridge: method names are looked up by the native library.
-keep class studio.camlink.ndi.NdiSender { *; }
-dontwarn studio.camlink.ndi.**

# ZXing QR generation.
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# kotlinx.serialization generated serializers.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class studio.camlink.**$$serializer { *; }
-keepclassmembers class studio.camlink.** {
    *** Companion;
}
-keepclasseswithmembers class studio.camlink.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# CameraX interop uses reflection on camera characteristics.
-keep class androidx.camera.camera2.interop.** { *; }

# Keep line numbers for useful native crash traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
