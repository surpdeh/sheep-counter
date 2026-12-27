plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.lint) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
}

// Pure Kotlin modules have no debug variant. These aliases make
// `./gradlew testDebugUnitTest lintDebug` cover them too.
subprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        tasks.register("testDebugUnitTest") { dependsOn("test") }
    }
    pluginManager.withPlugin("com.android.lint") {
        tasks.register("lintDebug") { dependsOn("lint") }
    }
}
