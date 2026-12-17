# The JNI bridge is called by name from C++.
-keep class dev.localmind.inference.NativeLlama { *; }
-keepclasseswithmembernames class * { native <methods>; }

# kotlinx.serialization models are built reflectively for JsonElement only.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
