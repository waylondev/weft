# kotlinx.serialization：保留生成的序列化器
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keep,includedescriptorclasses class dev.waylon.weft.**$$serializer { *; }
-keepclasseswithmembers class dev.waylon.weft.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Media3
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.**
