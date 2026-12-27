import groovy.json.JsonSlurper
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.surpdeh.sheepcounter.detect"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** Downloads the models named in [sha256], checks them, and writes each with a list of its labels. */
@CacheableTask
abstract class FetchModels : DefaultTask() {
    @get:Input
    abstract val baseUrl: Property<String>

    /** File name to SHA-256. */
    @get:Input
    abstract val sha256: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val folder = outputDir.get().asFile
        folder.deleteRecursively()
        folder.mkdirs()
        sha256.get().forEach { (name, expected) ->
            val file = folder.resolve(name)
            val connection = URI("${baseUrl.get()}/$name").toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }
            connection.getInputStream().use { input -> file.outputStream().use(input::copyTo) }
            val actual = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            if (actual != expected) {
                file.delete()
                throw GradleException("$name has SHA-256 $actual, expected $expected")
            }
            folder.resolve("$name.labels.txt").writeText(labels(file).joinToString("\n"))
        }
    }

    /** Ultralytics appends a zip that holds metadata.json to its models. */
    private fun labels(model: File): List<String> = ZipFile(model).use { zip ->
        val metadata = JsonSlurper().parse(zip.getInputStream(zip.getEntry("metadata.json"))) as Map<*, *>
        val names = metadata["names"] as Map<*, *>
        List(names.size) { names[it.toString()] as String }
    }
}

val fetchModels = tasks.register<FetchModels>("fetchModels") {
    baseUrl.set("https://github.com/ultralytics/yolo-flutter-app/releases/download/v0.7.0")
    sha256.put("yolo26s_w8a32.tflite", "ad2b2332f130c12470191835865d49b1a0d474570a964eef798bf7387e4ae510")
    sha256.put("yolo26n_w8a32.tflite", "15c3726c854de95b3b676aa677f7f57727cb61221012aa741a9cc383c1665e50")
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchModels, FetchModels::outputDir)
    }
}

dependencies {
    api(project(":capture"))
    implementation(libs.litert)
    implementation(libs.litert.gpu)

    testImplementation(libs.junit)
    androidTestImplementation(project(":testing"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
