# HOG CarLink: R8 shrinks unused library code only (review 2026-12-03, item 84).
# No renaming: logs, crash reports and the dex helpers launched by class name stay readable.
-dontobfuscate
# Our own code: started by class name from app_process (dex/), the car host, intents and reflection.
-keep class com.yegorkapomidorka.headswap.** { *; }
# Car App templates from other apps are rebuilt by reflection.
-keep class androidx.car.app.** { *; }
# Crypto providers register their algorithms by class name.
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.pqc.jcajce.provider.** { *; }
# Wireless adb pairing library.
-keep class com.flyfishxu.kadb.** { *; }
# LDAP certificate lookup inside Bouncy Castle: not on Android and never called here.
-dontwarn javax.naming.**
