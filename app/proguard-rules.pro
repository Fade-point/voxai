-keep class com.voxai.local.vision.NativeLlamaRuntime { *; }
-keep class com.voxai.local.VoxApp { *; }
-keep class com.voxai.local.service.VoxAccessibilityService { *; }
-keep class com.voxai.local.service.VoxSessionService { *; }
-keep class com.voxai.local.service.VoxTileService { *; }
-keep class com.voxai.local.service.StopActionReceiver { *; }
-keep class com.voxai.local.service.ModelDownloadService { *; }
-keep class com.voxai.local.service.DownloadCancelReceiver { *; }

-keepclassmembers class com.voxai.local.vision.NativeLlamaRuntime {
    native <methods>;
}

-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** {
    native <methods>;
}

-dontwarn kotlinx.coroutines.**
