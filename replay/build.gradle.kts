import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.lint)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// The code that reads the model's output is the app's own. The rest of `detect` needs Android.
sourceSets.main {
    kotlin.srcDir(rootProject.file("detect/src/main/kotlin"))
    kotlin.exclude("**/YoloDetector.kt")
}

application {
    mainClass.set("io.github.surpdeh.sheepcounter.replay.MainKt")
}

dependencies {
    implementation(project(":counting"))
    implementation(project(":testing"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    inputs.file(rootProject.file("capture/src/androidTest/assets/dropped-frames.mp4"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
