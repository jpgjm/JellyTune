# kotlinx.serialization: keep the generated serializers of @Serializable classes (DTOs, saved records, nav keys)
-keepclassmembers @kotlinx.serialization.Serializable class com.example.jellytune.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.example.jellytune.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Ktor / OkHttp optional dependencies that are not on Android
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.utils.io.jvm.javaio.**
