plugins {
    id("com.android.application") version "9.5.3" apply false
    // Kotlin is built into Android Gradle Plugin 9; this line only sets the Kotlin compiler version.
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
