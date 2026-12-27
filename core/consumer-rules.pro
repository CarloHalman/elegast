# The speech engine's native code finds its Kotlin classes, fields and constructors by name, so R8 keeps all of them.
-keep class com.k2fsa.sherpa.onnx.** { *; }
