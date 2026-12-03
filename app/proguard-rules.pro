# Shizuku AIDL UserService (instantiated reflectively by Shizuku server)
-keep class com.airforce.boost.IShellService { *; }
-keep class com.airforce.boost.IShellService$* { *; }
-keep class com.airforce.boost.shell.ShellUserService { *; }
-keepclassmembers class com.airforce.boost.shell.ShellUserService { *; }
-keep class rikka.shizuku.** { *; }

# Local :libadb (includes JCA Provider/Spi classes & reflective Conscrypt/NativeCrypto calls)
-keep class io.github.muntashirakon.adb.** { *; }
-keep class io.github.muntashirakon.crypto.spake2.** { *; }
-dontnote org.apache.harmony.xnet.provider.jsse.NativeCrypto
-dontwarn org.apache.harmony.xnet.provider.jsse.NativeCrypto

# Conscrypt TLSv1.3 provider & reflective exportKeyingMaterial / JNI NativeCrypto
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-dontwarn com.android.org.conscrypt.**

# BouncyCastle (X.509 cert builder, content signer, HKDF/AES-GCM pairing cipher)
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.asn1.** { *; }
-keep class org.bouncycastle.cert.** { *; }
-keep class org.bouncycastle.operator.** { *; }
-dontwarn org.bouncycastle.**
