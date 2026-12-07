# Preserve Activity XML onClick handlers and ViewBinding/Fragment classes
-keepclassmembers class * extends android.app.Activity {
    public void *(android.view.View);
}

# Preserve OSMDroid views and tile/overlay classes
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
-dontwarn org.metalev.multitouch.**

# Preserve BouncyCastle Ed25519 verification path while allowing R8 to strip unused ciphers
-keep class org.bouncycastle.crypto.signers.Ed25519Signer { *; }
-keep class org.bouncycastle.crypto.params.Ed25519PublicKeyParameters { *; }
-keep class org.bouncycastle.math.ec.rfc8032.Ed25519 { *; }
-keep class org.bouncycastle.util.encoders.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn org.slf4j.**
