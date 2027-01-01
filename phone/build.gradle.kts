import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.security.MessageDigest

plugins { id("com.android.application"); kotlin("android"); kotlin("plugin.serialization"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "dev.trailpulse.phone"
    compileSdk = 36
    defaultConfig { applicationId = "dev.trailpulse.app"; minSdk = 31; targetSdk = 36; versionCode = providers.gradleProperty("ciVersionCode").orNull?.toInt() ?: 10; versionName = "0.8.0" + (providers.gradleProperty("ciVersionSuffix").orNull?.let { "-$it" } ?: ""); testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    // CI supplies the existing private development key only for publishing.
    providers.environmentVariable("TRAILPULSE_SIGNING_STORE_FILE").orNull?.let { signingFile ->
        signingConfigs.getByName("debug") {
            storeFile = file(signingFile)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
    androidResources { noCompress += "apk" }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    implementation("androidx.wear:wear-remote-interactions:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}


/** Bundle the matching watch build into every phone variant, never a manually copied APK. */
abstract class BundleWatchInstaller : DefaultTask() {
    @get:InputDirectory abstract val watchApkDirectory: DirectoryProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun bundle() {
        val folder=watchApkDirectory.get().asFile
        val metadata=JsonSlurper().parse(folder.resolve("output-metadata.json")) as Map<*,*>
        val artifact=(metadata["elements"] as List<*>).single() as Map<*,*>
        val apk=folder.resolve(artifact["outputFile"] as String)
        check(apk.isFile) { "Matching watch APK is missing: $apk" }
        val destination=outputDirectory.get().asFile.resolve("watch").apply { mkdirs() }
        apk.copyTo(destination.resolve("TrailPulse-watch.apk"),overwrite=true)
        val digest=MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input -> val buffer=ByteArray(65536); while(true) {
            val n=input.read(buffer); if(n<0) break; digest.update(buffer,0,n)
        } }
        destination.resolve("installer.json").writeText(JsonOutput.toJson(mapOf(
            "version" to artifact["versionName"], "versionCode" to artifact["versionCode"],
            "sha256" to digest.digest().joinToString("") { "%02x".format(it) }, "bytes" to apk.length())))
    }
}
androidComponents.onVariants { variant ->
    val variantTask=variant.name.replaceFirstChar { it.uppercase() }
    val bundle=tasks.register<BundleWatchInstaller>("bundle${variantTask}WatchInstaller") {
        dependsOn(":wear:assemble$variantTask")
        watchApkDirectory.set(project(":wear").layout.buildDirectory.dir("outputs/apk/${variant.name}"))
        outputDirectory.set(layout.buildDirectory.dir("generated/watchInstaller/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(bundle,BundleWatchInstaller::outputDirectory)
}
