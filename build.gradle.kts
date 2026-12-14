plugins {
    id("com.android.application") version "9.5.3" apply false
    // Kotlin встроен в плагин Android 9; эта строка только задаёт версию компилятора Kotlin.
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
