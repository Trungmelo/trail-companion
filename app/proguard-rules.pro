# Giữ class cho Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.trailcompanion.vn.**$$serializer { *; }
-keepclassmembers class com.trailcompanion.vn.** { *** Companion; }
-keepclasseswithmembers class com.trailcompanion.vn.** { kotlinx.serialization.KSerializer serializer(...); }

# osmdroid
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Eclipse Paho MQTT
-keep class org.eclipse.paho.client.mqttv3.** { *; }
-dontwarn org.eclipse.paho.client.mqttv3.**

# ML Kit Image Labeling
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
