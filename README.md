# SBB

Initial Android browser foundation.
- Launcher icon included in standard Android mipmap densities.
- Shallow source placement: MainActivity.kt is directly under app/src/main/java.
- Send attempts the webpage's own Send action; it is not Share.
- File attempts the webpage's attachment/upload control.
- Java and Kotlin targets are both JVM 17.
- GitHub Actions runs for pushes to all branches and manual dispatch.

Build using JDK 17 and Gradle 8.9+: `gradle assembleDebug`.
The Send/File web-page selectors are initial integration points and may need adjustment if the website changes.
