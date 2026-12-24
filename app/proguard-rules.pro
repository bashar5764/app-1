# Preserve kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.openmoney.app.data.backup.**$$serializer { *; }
-keepclassmembers class io.openmoney.app.data.backup.** {
    *** Companion;
}
-keepclasseswithmembers class io.openmoney.app.data.backup.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Preserve Room entities and database
-keep class io.openmoney.app.data.local.** { *; }
