import java.util.zip.ZipFile
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

val appVersion = providers.gradleProperty("appVersion").get()

/** Android installs an update only when this number is higher. */
val appVersionCode = Regex("""(0|[1-9]\d{0,4})\.(0|[1-9]\d?)\.(0|[1-9]\d?)""").matchEntire(appVersion)
    ?.destructured?.let { (major, minor, patch) -> major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt() }
    ?: throw GradleException("appVersion is \"$appVersion\". It must be three plain numbers, such as 0.1.0, with the last two at most 99.")

val releaseKeystore = providers.environmentVariable("RELEASE_KEYSTORE").orNull

android {
    namespace = "io.github.surpdeh.sheepcounter.app"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "io.github.surpdeh.sheepcounter"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (releaseKeystore != null) {
        val password = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").orNull
            ?: throw GradleException("RELEASE_KEYSTORE is set, so RELEASE_KEYSTORE_PASSWORD must be set too.")
        signingConfigs.create("release") {
            storeFile = file(releaseKeystore)
            storePassword = password
            keyAlias = "sheep-counter"
            keyPassword = password
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }

    buildTypes {
        // Measures speed on a real phone. It is built like the release app, because debug code runs slower.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        checkDependencies = true
    }
}

@CacheableTask
abstract class WriteLicences : DefaultTask() {
    @get:Input
    abstract val modules: SetProperty<String>

    @get:Input
    abstract val licenceByModulePrefix: MapProperty<String, String>

    @get:Input
    abstract val otherLicences: MapProperty<String, String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val appLicence: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apacheLibrary: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val liteRtLibraries: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val folder = outputDir.get().asFile.resolve("licences")
        folder.deleteRecursively()
        folder.mkdirs()
        val rows = otherLicences.get().toSortedMap().map { (name, licence) -> "$name\t\t$licence" } +
            modules.get().sorted().map { "${it.substringBeforeLast(':')}\t${it.substringAfterLast(':')}\t${licenceOf(it)}" }
        folder.resolve("components.tsv").writeText(rows.joinToString("\n"))
        appLicence.get().asFile.copyTo(folder.resolve("AGPL-3.0.txt"))
        folder.resolve("Apache-2.0.txt").writeText(textIn(apacheLibrary.singleFile, "META-INF/androidx/activity/activity/LICENSE.txt"))
        // The licence has terms of its own at the end, so it cannot stand in for the Apache text.
        val notices = listOf("LICENSE", "THIRD_PARTY_NOTICE.txt").map { name ->
            liteRtLibraries.map { textIn(it, name) }.distinct().singleOrNull()
                ?: throw GradleException("The LiteRT libraries do not all have the same $name, so the app has to show each of them.")
        }
        folder.resolve("LiteRT-notices.txt").writeText(notices.joinToString("\n\n"))
    }

    private fun licenceOf(module: String) =
        licenceByModulePrefix.get().filterKeys { module.startsWith("$it.") || module.startsWith("$it:") }.maxByOrNull { it.key.length }?.value
            ?: throw GradleException("$module has no licence in app/build.gradle.kts. Check that it is compatible with AGPL-3.0, then add it.")

    private fun textIn(library: File, name: String) = ZipFile(library).use { zip ->
        val entry = zip.getEntry(name) ?: throw GradleException("${library.name} has no $name")
        zip.getInputStream(entry).reader().readText()
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        fun libraries(isWanted: (ModuleComponentIdentifier) -> Boolean) =
            variant.runtimeConfiguration.incoming.artifactView { componentFilter { it is ModuleComponentIdentifier && isWanted(it) } }.artifacts
        val writeLicences = tasks.register<WriteLicences>("write${name}Licences") {
            modules.set(libraries { true }.resolvedArtifacts.map { all -> all.map { it.id.componentIdentifier.displayName } })
            licenceByModulePrefix.putAll(
                mapOf(
                    "androidx" to "Apache-2.0",
                    "androidx.camera:camera-core" to "Apache-2.0 and BSD-3-Clause",
                    "com.google.ai.edge.litert" to "Apache-2.0",
                    "com.google.auto.value" to "Apache-2.0",
                    "com.google.dagger" to "Apache-2.0",
                    "com.google.errorprone" to "Apache-2.0",
                    "com.google.guava" to "Apache-2.0",
                    "com.google.j2objc" to "Apache-2.0",
                    "jakarta.inject" to "Apache-2.0",
                    "javax.inject" to "Apache-2.0",
                    "org.jetbrains" to "Apache-2.0",
                    "org.jspecify" to "Apache-2.0",
                ),
            )
            otherLicences.putAll(mapOf("Barlow font" to "OFL-1.1", "YOLO26s model" to "AGPL-3.0"))
            appLicence.set(rootProject.layout.projectDirectory.file("LICENSE"))
            apacheLibrary.from(libraries { it.group == "androidx.activity" && it.module == "activity" }.artifactFiles)
            liteRtLibraries.from(libraries { it.group == "com.google.ai.edge.litert" }.artifactFiles)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(writeLicences, WriteLicences::outputDir)
    }
}

dependencies {
    implementation(project(":counting"))
    implementation(project(":detect"))
    implementation(project(":capture"))
    implementation(project(":feedback"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    "benchmarkImplementation"(project(":testing"))

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(project(":testing"))
    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)

    androidTestImplementation(project(":testing"))
    androidTestImplementation(libs.androidx.camera.view)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
