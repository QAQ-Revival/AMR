import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Desktop preview of the app's screens: the same Compose sources as :app, rendered on the JVM
// with sample data. `./gradlew :preview:run` opens a window; with `--args="shots <dir>"` it
// writes screenshots instead. Nothing here ships in the APK.

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

/** Turns the app's string names into the `R.string` / `R.plurals` constants the shared sources use. */
abstract class GenerateR : DefaultTask() {
    @get:InputFile
    abstract val strings: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val text = strings.get().asFile.readText()
        fun names(tag: String) = Regex("<$tag\\s+name=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.toList()
        val stringNames = names("string")
        val pluralNames = names("plurals")
        val source = buildString {
            appendLine("package org.qaqrevival.amr")
            appendLine()
            appendLine("object R {")
            appendLine("    object string {")
            stringNames.forEachIndexed { i, name -> appendLine("        const val $name: Int = ${i + 1}") }
            appendLine("    }")
            appendLine("    object plurals {")
            pluralNames.forEachIndexed { i, name -> appendLine("        const val $name: Int = ${100_000 + i}") }
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("object RNames {")
            appendLine("    val strings: List<String> = listOf(${stringNames.joinToString { "\"$it\"" }})")
            appendLine("    val plurals: List<String> = listOf(${pluralNames.joinToString { "\"$it\"" }})")
            appendLine("}")
        }
        val file = output.get().asFile.resolve("org/qaqrevival/amr/R.kt")
        file.parentFile.mkdirs()
        file.writeText(source)
    }
}

val generateR = tasks.register<GenerateR>("generateR") {
    strings.set(rootProject.layout.projectDirectory.file("app/src/main/res/values/strings.xml"))
    output.set(layout.buildDirectory.dir("generated/r"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
    }
    sourceSets.main {
        kotlin.srcDir(generateR)
        // Screens and the Android-free model files of the app.
        kotlin.srcDir(rootProject.layout.projectDirectory.dir("app/src/main/kotlin"))
        kotlin.include(
            "org/qaqrevival/amr/R.kt",
            "org/qaqrevival/amr/ui/**",
            "org/qaqrevival/amr/**/*Models.kt",
            "org/qaqrevival/amr/core/Common.kt",
            "org/qaqrevival/amr/library/ContentTypes.kt",
            "org/qaqrevival/amr/viewer/BundleViewer.kt",
            "org/qaqrevival/amr/preview/**",
            "androidx/**",
        )
    }
}

sourceSets.main {
    resources.srcDir(rootProject.layout.projectDirectory.dir("app/src/main/res"))
    resources.srcDir(rootProject.layout.projectDirectory.dir("app/src/main/assets"))
    resources.include("values*/strings.xml", "catalog/operators.json", "catalog/resources.json")
}

dependencies {
    implementation(project(":unity"))
    implementation(compose.desktop.currentOs)
    implementation(libs.miuix.desktop.ui)
    implementation(libs.miuix.desktop.preference)
    implementation(libs.miuix.desktop.icons)
    implementation(libs.miuix.desktop.glass)
    implementation(libs.miuix.desktop.nav)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.navigationevent.compose)
}

// Bundles for the viewer pages (`-Pamr.samples=<dir>`, files named by game path with `__` for `/`)
// and pictures of the textures the JVM cannot decode (`-Pamr.textures=<dir>` of `<pathId>.png`).
tasks.withType<JavaExec>().configureEach {
    providers.gradleProperty("amr.samples").orNull?.let { systemProperty("amr.samples", it) }
    providers.gradleProperty("amr.textures").orNull?.let { systemProperty("amr.textures", it) }
}

compose.desktop {
    application {
        mainClass = "org.qaqrevival.amr.preview.MainKt"
    }
}
