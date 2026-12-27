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
