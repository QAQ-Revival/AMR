# Shizuku and libsu instantiate these by class name in the privileged process.
# The AIDL interface itself may be renamed: both ends are in this APK and it is addressed by its descriptor string.
-keep class org.qaqrevival.amr.privileged.PrivilegedService { <init>(...); }
-keep class org.qaqrevival.amr.privileged.RootServiceHost { <init>(...); }

-keep class org.qaqrevival.amr.unity.NativeKernels { *; }

# Move renamed classes into one flat package.
-repackageclasses

# Archive libraries reflectively load optional codecs.
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.objectweb.asm.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.slf4j.**
-dontwarn javax.xml.**
-keep class org.tukaani.xz.** { *; }
