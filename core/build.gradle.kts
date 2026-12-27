import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

// A file fetched at build time, checked against its SHA-256 and kept in the Gradle user home, so no binary sits in the
// repository.
abstract class PinnedFetch : DefaultTask() {
    @get:Internal
    abstract val cacheDir: DirectoryProperty

    /** The cached copy of [url] named [name], downloaded first when it is missing or does not match [sha]. */
    protected fun pinned(url: String, sha: String, name: String): File {
        val cached = cacheDir.get().asFile.resolve(name)
        if (matches(cached, sha)) return cached
        cached.parentFile.mkdirs()
        val part = File(cached.path + ".part")
        URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        check(matches(part, sha)) { "The download of $url does not match its checksum" }
        Files.move(part.toPath(), cached.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return cached
    }

    private fun matches(file: File, sha: String): Boolean {
        if (!file.isFile) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha
    }
}

// The sherpa-onnx Android archive holds the speech engine: Kotlin classes and native libraries. Only the phone type
// (arm64-v8a) is taken. Add more in the Gradle property elegastAbis, for example "arm64-v8a,x86_64" for an emulator.
// Only the JNI library and the ONNX runtime it links to are taken: the C and C++ interface libraries are never loaded.
abstract class FetchSherpa : PinnedFetch() {
    @get:Input
    abstract val abis: ListProperty<String>

    @get:OutputFile
    abstract val classesJar: RegularFileProperty

    @get:OutputDirectory
    abstract val jniDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val version = "2.0.4"
        val cached = pinned(
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar",
            "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc",
            "sherpa-onnx-$version.aar",
        )

        val nativeLibs = setOf("libsherpa-onnx-jni.so", "libonnxruntime.so")
        val jarTarget = classesJar.get().asFile
        val jniTarget = jniDir.get().asFile
        jniTarget.deleteRecursively()
        jarTarget.parentFile.mkdirs()
        ZipFile(cached).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory }.forEach { entry ->
                val name = entry.name
                val target = when {
                    name == "classes.jar" -> jarTarget
                    abis.get().any { name.startsWith("jni/$it/") } && name.substringAfterLast('/') in nativeLibs -> jniTarget.resolve(name.removePrefix("jni/"))
                    else -> null
                } ?: return@forEach
                target.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
    }
}

val abiList = (providers.gradleProperty("elegastAbis").orNull ?: "arm64-v8a").split(",").map { it.trim() }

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
    namespace = "nl.elegast.core"
    compileSdk = 36
    defaultConfig {
        minSdk = 29
        ndk { abiFilters += abiList }
        // Rules a shrinking app build applies to this module and the speech engine in it.
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isReturnDefaultValues = true
    // The bench code that needs no phone is compiled into the unit tests of the debug build as well, so it is tested there
    // (AGP builds unit tests for debug only). It is not part of the debug app.
    sourceSets.getByName("test").kotlin.directories.add("src/bench/kotlin/nl/elegast/core/bench")
    buildTypes {
        // The bench build is the debug build plus the measuring code in src/bench. It never ships in debug or release.
        create("bench") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
        }
    }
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
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.commons.compress)
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
}

// The Silero voice detector model is fetched the same way and added to the app's assets.
abstract class FetchVad : PinnedFetch() {
    @get:OutputDirectory
    abstract val assetsDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val sha = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"
        val cached = pinned("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", sha, "silero_vad-$sha.onnx")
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
