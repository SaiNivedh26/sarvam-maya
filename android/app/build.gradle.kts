plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Twilio number comes from the project's .env, so it is not stored in the source.
val twilioNumber = rootProject.file("../.env").readLines()
    .first { it.startsWith("twilio_number") }.substringAfter("=").trim().trim('"', '\'')

android {
    namespace = "com.sarvammaya.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.sarvammaya.app"
        minSdk = 31
        targetSdk = 34
        // server/publish_app.py raises these for each build it publishes
        versionCode = (findProperty("mayaCode") as String?)?.toInt() ?: 1
        versionName = findProperty("mayaName") as String? ?: "dev"
        buildConfigField("String", "TWILIO_NUMBER", "\"$twilioNumber\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
