# Keep Wear OS Tile & Complication entry points
-keep class com.riviango.wear.tile.RivianStatusTileService { *; }
-keep class com.riviango.wear.improvements.complication.RivianBatteryComplicationService { *; }

# Keep OkHttp / Kotlin coroutines internals safely
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
