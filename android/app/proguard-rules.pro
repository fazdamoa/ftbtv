# kotlinx.serialization, Retrofit, OkHttp, Media3 and Coil ship consumer rules. Keep our DTO serializers explicitly too.
-keep,includedescriptorclasses class app.ftbtv.core.model.**$$serializer { *; }
-keepclassmembers class app.ftbtv.core.model.** { *** Companion; }
-keepclasseswithmembers class app.ftbtv.core.model.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class app.ftbtv.core.data.settings.TrackChoice { *; }
# Navigation type-safe routes are serializable
-keep class app.ftbtv.core.ui.nav.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
