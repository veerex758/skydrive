# LiteRT-LM has JNI/native runtime entry points. Keep the public bridge classes
# and model runtime metadata in minified release builds.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
