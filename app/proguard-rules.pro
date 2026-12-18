-keep class com.voxai.local.vision.NativeLlamaRuntime { *; }
-keep class com.voxai.local.VoxApp { *; }
-keep class com.voxai.local.service.VoxAccessibilityService { *; }
-keep class com.voxai.local.service.VoxSessionService { *; }
-keep class com.voxai.local.service.VoxTileService { *; }
-keep class com.voxai.local.service.StopActionReceiver { *; }

-keepclassmembers class com.voxai.local.vision.NativeLlamaRuntime {
    native <methods>;
}

-dontwarn kotlinx.coroutines.**
