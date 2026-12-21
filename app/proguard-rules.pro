# UAO System ProGuard / R8 Rules (prepared conservatively; isMinifyEnabled stays false until full release verification)

-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Room Entities & DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keepclassmembers @androidx.room.Entity class * { *; }

# Moshi JSON models
-keepclassmembers class com.example.core.models.** { *; }
-keepclassmembers class com.example.core.projects.** { *; }
-keepclassmembers class com.example.core.ai.** { *; }
-keep class *JsonAdapter { *; }

# LiteRT native runtime & JNI bindings
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litert.**

# Firebase AI Logic & App Check
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**
