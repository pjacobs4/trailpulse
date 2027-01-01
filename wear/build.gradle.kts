plugins { id("com.android.application"); kotlin("android"); kotlin("plugin.serialization"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "dev.trailpulse.wear"
    compileSdk = 36
    defaultConfig { applicationId = "dev.trailpulse.app"; minSdk = 30; targetSdk = 36; versionCode = providers.gradleProperty("ciVersionCode").orNull?.toInt() ?: 7; versionName = "0.5.1" + (providers.gradleProperty("ciVersionSuffix").orNull?.let { "-$it" } ?: ""); testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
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
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.wear:wear:1.4.0")
    implementation("androidx.wear:wear-ongoing:1.1.0")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    // Wear pulls an old Fragment transitively; permission results require Fragment 1.3+.
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    implementation("androidx.health:health-services-client:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")
}
