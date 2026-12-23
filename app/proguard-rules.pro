# ShiftPlan R8/ProGuard rules for smaller, faster release APKs & tiny delta patches.

# Keep Kotlinx Serialization metadata & generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ua.ami.shiftplan.**$$serializer { *; }
-keepclassmembers class ua.ami.shiftplan.** {
    *** Companion;
}
-keepclasseswithmembers class ua.ami.shiftplan.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room entities, DAOs, and database classes intact for migrations & schema safety
-keep class ua.ami.shiftplan.data.db.** { *; }
-keep class ua.ami.shiftplan.data.prefs.** { *; }
-keep class ua.ami.shiftplan.data.update.** { *; }
-keep class ua.ami.shiftplan.data.backup.** { *; }
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Keep Android manifest components & Compose BuildConfig
-keep class ua.ami.shiftplan.ShiftPlanApp { *; }
-keep class ua.ami.shiftplan.MainActivity { *; }
-keep class ua.ami.shiftplan.platform.** { *; }
-keep class ua.ami.shiftplan.BuildConfig { *; }

# Keep stack trace line numbers for easier debugging
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
