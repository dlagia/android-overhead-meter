# Keep JNI bridge methods intact under R8 minification
-keep class io.github.dlagia.aom.nativebridge.NativeProbe {
    native <methods>;
    public static long reflectTarget(long);
}
