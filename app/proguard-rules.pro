# R8 rules for the release build (app/build.gradle: minifyEnabled + shrinkResources).
# Classes named in the manifest and layouts are kept by AAPT's generated rules; this file covers
# what is reached by reflection, JNI or a serialiser, which R8 cannot see.

# Keep line numbers in crash stack traces; the mapping file (build/outputs/mapping/release) de-obfuscates them.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---------------------------------------------------------------------------
# Gson (2.10.1 ships no R8 rules of its own)
# ---------------------------------------------------------------------------
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses
-dontwarn sun.misc.**
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Models Gson reads and writes by field name. Renaming a field would change the JSON (exports,
# SQLite columns in TrackDatabase, the AutoCheck cache in SharedPreferences) or break parsing.
-keep class com.obddroid.features.trackmode.data.Track { <fields>; <init>(); }
-keep class com.obddroid.features.trackmode.data.Track$* { <fields>; <init>(); }
-keep class com.obddroid.features.trackmode.data.LapTime { <fields>; <init>(); }
-keep class com.obddroid.features.trackmode.data.LapTime$* { <fields>; <init>(); }
-keep class com.obddroid.features.vehiclehistory.model.** { <fields>; <init>(); }
-keep class com.obddroid.utils.VehicleData { <fields>; <init>(); }
-keep class com.obddroid.utils.NhtsaVINDecoder$NhtsaResponse { <fields>; <init>(); }
-keep class com.obddroid.utils.NhtsaVINDecoder$NhtsaField { <fields>; <init>(); }
-keep class io.github.recalllookup.core.RecallRecord { <fields>; <init>(); }
-keep class io.github.recalllookup.core.RecallResponse { <fields>; <init>(); }
-keep class io.github.recalllookup.core.RecallResponse$* { <fields>; <init>(); }

# ---------------------------------------------------------------------------
# Fields the app reads by name through java.lang.reflect
# ---------------------------------------------------------------------------
# EcuManager and StateManager read ElmProt.ecuAddresses.
-keepclassmembers class com.obddroid.obd.ElmProt {
    *** ecuAddresses;
}
# ExportTask.extractSeriesData reads "label" and "entries" from its own SeriesData and ChartActivity's.
-keepclassmembers class com.obddroid.utils.ExportTask$SeriesData {
    *** label;
    *** entries;
}
-keepclassmembers class com.obddroid.ui.activities.ChartActivity$ChartSeriesData {
    *** label;
    *** entries;
}

# ---------------------------------------------------------------------------
# Retrofit interface (nhtsa-recall-lookup); Retrofit 2.9 ships its own rules,
# these keep the API interface and its generic signatures.
# ---------------------------------------------------------------------------
-keep,allowobfuscation interface io.github.recalllookup.core.RecallLookupService$NHTSARecallApiService
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}

# ---------------------------------------------------------------------------
# Libraries
# ---------------------------------------------------------------------------
# jSerialComm: the native library calls back into Java fields and methods by name.
-keep class com.fazecast.jSerialComm.** { *; }
-dontwarn com.fazecast.jSerialComm.**

# usb-serial-for-android: drivers are found per device class.
-keep class com.hoho.android.usbserial.driver.** { *; }

# HiveMQ MQTT client (netty, jctools, rxjava, dagger): netty reaches classes by name.
-keep class com.hivemq.client.** { *; }
-keep class io.netty.** { *; }
-keepclassmembers class org.jctools.queues.** { *; }
-dontwarn com.hivemq.client.**
-dontwarn io.netty.**
-dontwarn org.jctools.**
-dontwarn reactor.blockhound.**
-dontwarn org.slf4j.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.eclipse.jetty.**
-dontwarn com.jcraft.jzlib.**
-dontwarn com.ning.compress.**
-dontwarn lzma.sdk.**
-dontwarn net.jpountz.**
-dontwarn com.github.luben.zstd.**
-dontwarn com.aayushatharva.brotli4j.**
-dontwarn com.google.protobuf.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn io.netty.internal.tcnative.**
-dontwarn javax.annotation.**

# Markwon (+ syntax-highlight / Prism4j)
-keep class io.noties.markwon.** { *; }
-dontwarn io.noties.markwon.**
-dontwarn io.noties.prism4j.**
-dontwarn org.commonmark.**

# MPAndroidChart: animators set properties by name ("phaseX", "phaseY").
-keep class com.github.mikephil.charting.** { *; }
