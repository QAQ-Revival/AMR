import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(libs.xz)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    providers.gradleProperty("amr.nativeTest").orNull?.let { systemProperty("amr.nativeTest", it) }
    providers.gradleProperty("amr.android").orNull?.let { systemProperty("amr.android", it) }
    providers.gradleProperty("amr.chararts").orNull?.let { systemProperty("amr.chararts", it) }
    // Point at an Arknights bundle directory to run the real-data checks, e.g.
    // ./gradlew :unity:test -Pamr.bundles="D:/Games/Arknights/Arknights_Data/StreamingAssets/AB/Windows"
    providers.gradleProperty("amr.bundles").orNull?.let { systemProperty("amr.bundles", it) }
    providers.gradleProperty("amr.dump").orNull?.let { systemProperty("amr.dump", it) }
    providers.gradleProperty("amr.samples").orNull?.let { systemProperty("amr.samples", it) }
    // A folder with `<name>.ab`, `<name>.original.ab` and its record `<name>.json` for each mod to cut into parts:
    // ./gradlew :unity:test --tests "*BundleCutTest" -Pamr.cuts="D:/tmp/cuts"
    providers.gradleProperty("amr.cuts").orNull?.let { systemProperty("amr.cuts", it) }
    // A folder with `original.ab` and `mod.ab` of one large bundle, to merge under a phone-sized heap:
    // ./gradlew :unity:test --tests "*LargeMergeTest" -Pamr.large="D:/tmp/big" -Pamr.heap=512m
    providers.gradleProperty("amr.large").orNull?.let { systemProperty("amr.large", it) }
    maxHeapSize = providers.gradleProperty("amr.heap").orNull ?: "2g"
}

tasks.register<JavaExec>("stockIndex") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("org.qaqrevival.amr.unity.StockIndex")
    args(providers.gradleProperty("amr.pc").get(), rootProject.file("app/src/main/assets/stock_pc.bin"))
    maxHeapSize = "1g"
}
