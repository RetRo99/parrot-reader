# onnxruntime's native code builds and reads its Java objects (OnnxTensor, OrtSession,
# OnnxValue, ...) through JNI by name, so R8 must not rename or drop them.
-keep class ai.onnxruntime.** { *; }

# commons-compress is not packaged without -Pparrot.ownVoice=true; the own-voice unpacker that uses it never runs then.
-dontwarn org.apache.commons.compress.**
