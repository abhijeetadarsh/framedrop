buildscript {
    dependencies {
        // AGP's built-in Kotlin support must read the metadata shipped by ZXing-C++.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
}