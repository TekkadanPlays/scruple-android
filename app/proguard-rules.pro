# Add project specific ProGuard rules here.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# Keep kotlinx.serialization generated serializers
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.scruple.wallet.**$$serializer { *; }
-keepclassmembers class com.scruple.wallet.** {
    *** Companion;
}
-keepclasseswithmembers class com.scruple.wallet.** {
    kotlinx.serialization.KSerializer serializer(...);
}
