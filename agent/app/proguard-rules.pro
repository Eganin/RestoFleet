# R8 сборки staging (реш. 617). Release пока без минификации; правила — для замеров RS1/RS2 на «боевой» сборке.

# HiveMQ MQTT Client и Netty: рефлексия и сервис-лоадеры внутри Netty; сохраняем целиком (размер не критичен)
-keep class com.hivemq.client.** { *; }
-keep class io.netty.** { *; }
-keepclassmembers class io.netty.** { *; }
-dontwarn io.netty.**
-dontwarn com.hivemq.client.**
-dontwarn org.jctools.**
-dontwarn reactor.blockhound.**
-dontwarn org.slf4j.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn com.aayushatharva.brotli4j.**
-dontwarn com.github.luben.zstd.**
-dontwarn com.jcraft.jzlib.**
-dontwarn com.ning.compress.**
-dontwarn lzma.sdk.**
-dontwarn net.jpountz.**
-dontwarn org.conscrypt.**
-dontwarn org.eclipse.jetty.**
-dontwarn org.bouncycastle.**
-dontwarn com.google.protobuf.**
-dontwarn javax.annotation.**
-dontwarn org.jetbrains.annotations.**
-dontwarn io.reactivex.**
-dontwarn dagger.**
-dontwarn javax.inject.**
-dontwarn org.osgi.**
-dontwarn sun.misc.**
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn org.openjsse.**

# OkHttp (провижининг и пробы)
-dontwarn okhttp3.internal.platform.**
-dontwarn org.openjsse.**

# kotlinx.serialization: правила поставляются библиотекой; DTO протокола сохраняем явно — JSON-контракт
-keep class ru.restofleet.shared.protocol.** { *; }
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod

# ZXing и CameraX — правила в AAR, ZXing core — чистая Java
-dontwarn com.google.zxing.**
