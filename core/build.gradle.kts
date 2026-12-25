import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

// The sherpa-onnx Android archive holds the speech engine: Kotlin classes and native libraries. It is fetched at build
// time, checked against its SHA-256 and kept in the Gradle user home, so no binary sits in the repository. Only the
// phone type (arm64-v8a) is taken. Add more in the Gradle property voiceNotesAbis, for example "arm64-v8a,x86_64" for
// an emulator.
abstract class FetchSherpa : DefaultTask() {
    @get:Input
    abstract val abis: ListProperty<String>

    @get:OutputFile
    abstract val classesJar: RegularFileProperty

    @get:OutputDirectory
    abstract val jniDir: DirectoryProperty

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val version = "2.0.4"
        val sha = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar"
        fun ok(f: File) = f.isFile && MessageDigest.getInstance("SHA-256").also { digest ->
            f.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
        }.digest().joinToString("") { "%02x".format(it) } == sha

        val cached = cacheDir.get().asFile.resolve("sherpa-onnx-$version.aar")
        if (!ok(cached)) {
            cached.parentFile.mkdirs()
            val part = File(cached.path + ".part")
            URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            check(ok(part)) { "The downloaded sherpa-onnx archive does not match its checksum" }
            part.renameTo(cached)
        }

        val jarTarget = classesJar.get().asFile
        val jniTarget = jniDir.get().asFile
        jniTarget.deleteRecursively()
        jarTarget.parentFile.mkdirs()
        ZipFile(cached).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory }.forEach { entry ->
                val name = entry.name
                val target = when {
                    name == "classes.jar" -> jarTarget
                    abis.get().any { name.startsWith("jni/$it/") } && name.endsWith(".so") -> jniTarget.resolve(name.removePrefix("jni/"))
                    else -> null
                } ?: return@forEach
                target.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
    }
}

val abiList = (providers.gradleProperty("voiceNotesAbis").orNull ?: "arm64-v8a").split(",").map { it.trim() }

val fetchSherpa = tasks.register<FetchSherpa>("fetchSherpa") {
    abis.set(abiList)
    classesJar.set(layout.buildDirectory.file("sherpa/classes.jar"))
    jniDir.set(layout.buildDirectory.dir("sherpa/jniLibs"))
    cacheDir.set(layout.projectDirectory.dir(gradle.gradleUserHomeDir.resolve("sherpa-cache").path))
}

androidComponents {
    onVariants { variant -> variant.sources.jniLibs?.addGeneratedSourceDirectory(fetchSherpa, FetchSherpa::jniDir) }
}

android {
    namespace = "nl.voicenotes.core"
    compileSdk = 36
    defaultConfig {
        minSdk = 29
        ndk { abiFilters += abiList }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isReturnDefaultValues = true
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(files(fetchSherpa.flatMap { it.classesJar }))
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.commons.compress)
    implementation(libs.work.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
}

// The Silero voice detector model is fetched at build time the same way, checked against its SHA-256, and added to
// the app's assets, so the repository holds no binary.
abstract class FetchVad : DefaultTask() {
    @get:OutputDirectory
    abstract val assetsDir: DirectoryProperty

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val sha = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
        fun ok(f: File) = f.isFile && MessageDigest.getInstance("SHA-256").digest(f.readBytes())
            .joinToString("") { "%02x".format(it) } == sha

        val cached = cacheDir.get().asFile.resolve("silero_vad-$sha.onnx")
        if (!ok(cached)) {
            cached.parentFile.mkdirs()
            val part = File(cached.path + ".part")
            URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            check(ok(part)) { "The downloaded voice detector model does not match its checksum" }
            part.renameTo(cached)
        }
        val target = assetsDir.get().asFile.resolve("silero_vad.onnx")
        target.parentFile.mkdirs()
        cached.copyTo(target, overwrite = true)
    }
}

val fetchVad = tasks.register<FetchVad>("fetchVad") {
    assetsDir.set(layout.buildDirectory.dir("vad/assets"))
    cacheDir.set(layout.projectDirectory.dir(gradle.gradleUserHomeDir.resolve("sherpa-cache").path))
}

androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(fetchVad, FetchVad::assetsDir) }
}
