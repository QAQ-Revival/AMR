import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val gitCommitCount: Int = runCatching {
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(1).coerceAtLeast(1)

val gitShortHash: String = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "--short=12", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrDefault("").ifEmpty { "local" }

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

fun secret(name: String): String? = System.getenv(name) ?: localProperties.getProperty(name)

val androidNdkVersion = providers.gradleProperty("amrNdkVersion").getOrElse("30.0.15729638")

@Suppress("UnstableApiUsage")
android {
    namespace = "org.qaqrevival.amr"
    ndkVersion = androidNdkVersion
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/rustJni").get().asFile)
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "org.qaqrevival.amr"
        minSdk = 31
        ndk { abiFilters += "arm64-v8a" }
        targetSdk = 37
        versionCode = gitCommitCount
        versionName = "1.1.2"
        buildConfigField("String", "SOURCE_COMMIT", "\"$gitShortHash\"")
        buildConfigField("String", "REPOSITORY", "\"QAQ-Revival/AMR\"")
    }

    val keystore = secret("AMR_KEYSTORE_PATH")
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = secret("AMR_KEYSTORE_PASSWORD")
                keyAlias = secret("AMR_KEY_ALIAS")
                keyPassword = secret("AMR_KEY_PASSWORD")
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    androidResources {
        generateLocaleConfig = true
        // Keep only the languages the app is translated into, library strings included.
        localeFilters += listOf("en", "zh", "zh-rCN", "zh-rTW", "zh-rHK", "b+zh+Hant")
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.version",
                "/META-INF/versions/**",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
        // Exclude the unused libraries from Compose (path iteration before Android 14)
        // and DataStore (multi-process stores); the app uses neither and R8 drops their Java side.
        jniLibs {
            excludes += setOf("**/libandroidx.graphics.path.so", "**/libdatastore_shared_counter.so")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-Xannotation-default-target=param-property",
        )
    }
}

val rustTarget = "aarch64-linux-android"
val rustRoot = rootProject.layout.projectDirectory.dir("native")
val rustOutput = rootProject.layout.buildDirectory.dir("rust")
val rustLib = rustOutput.map { it.file("$rustTarget/release/libamr_native.so") }
val buildRust by tasks.registering(Exec::class) {
    val sdk = localProperties.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: error("Missing Android SDK")
    val host = System.getProperty("os.name")
    val toolchain = when {
        host.startsWith("Windows") -> "windows-x86_64/bin/clang.exe"
        host.startsWith("Mac") -> "darwin-x86_64/bin/clang"
        else -> "linux-x86_64/bin/clang"
    }
    val clang = File(sdk, "ndk/$androidNdkVersion/toolchains/llvm/prebuilt/$toolchain")
    inputs.files(rustRoot.file("Cargo.toml"), rustRoot.file("Cargo.lock"), rustRoot.dir("src"))
    inputs.property("ndk", androidNdkVersion)
    outputs.file(rustLib)
    workingDir(rustRoot)
    environment("CARGO_TARGET_DIR", rustOutput.get().asFile.absolutePath)
    environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", clang.absolutePath)
    environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS",
        "-Clink-arg=--target=aarch64-linux-android31 -Clink-arg=-Wl,-z,max-page-size=16384")
    commandLine("cargo", "build", "--release", "--target", rustTarget, "--locked")
    if (gradle.startParameter.isOffline) args("--offline")
}
val stageRust by tasks.registering(Sync::class) {
    dependsOn(buildRust)
    from(rustLib)
    into(layout.buildDirectory.dir("generated/rustJni/arm64-v8a"))
}
tasks.named("preBuild") { dependsOn(stageRust) }

// Ship precisely the AMR arm64 library in both build types.
tasks.matching { it.name == "packageRelease" || it.name == "packageDebug" }.configureEach {
    doLast {
        outputs.files.asFileTree.matching { include("**/*.apk") }.forEach { apk ->
            ZipFile(apk).use { zip ->
                val native = zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") }.toList()
                check(native == listOf("lib/arm64-v8a/libamr_native.so")) { "Unexpected native payload in ${apk.name}: $native" }
            }
        }
    }
}

tasks.withType<Test>().configureEach {
    // ./gradlew :app:testDebugUnitTest -Pamr.bundles=<folder with Arknights bundles>
    providers.gradleProperty("amr.bundles").orNull?.let { systemProperty("amr.bundles", it) }
    providers.gradleProperty("amr.android").orNull?.let { systemProperty("amr.android", it) }
    providers.gradleProperty("amr.cuts").orNull?.let { systemProperty("amr.cuts", it) }
    maxHeapSize = providers.gradleProperty("amr.heap").orNull ?: "2g"
}

dependencies {
    implementation(project(":unity"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.nav)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.libsu.core)
    implementation(libs.libsu.service)

    implementation(libs.zip4j)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.junrar)

    testImplementation(libs.junit)
}
