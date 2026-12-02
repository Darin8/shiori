plugins {
    id("com.android.application") version "9.1.0" apply false
    id("com.android.library") version "9.1.0" apply false
    // AGP 9 compiles Kotlin itself. Putting KGP 2.3.0 on the classpath pins that Kotlin version, which the
    // Compose compiler plugin below must match.
    id("org.jetbrains.kotlin.android") version "2.3.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.0" apply false
}
