plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Maya's address comes from the project's .env, so it is not stored in the source. -PmayaServer tries out another
val server = findProperty("mayaServer") as String? ?: rootProject.file("../.env").readLines()
    .first { it.startsWith("maya_app_url") }.substringAfter("=").trim().trim('"', '\'')

android {
    namespace = "com.sarvammaya.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.sarvammaya.app"
        minSdk = 31
        targetSdk = 34
        // worker/publish.py raises these for each build it publishes
        versionCode = (findProperty("mayaCode") as String?)?.toInt() ?: 1
        versionName = findProperty("mayaName") as String? ?: "dev"
        buildConfigField("String", "SERVER", "\"$server\"")
    }
    // the same key as every build so far, or phones would refuse the update. Google knows the app by it too
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // Android's own is empty in tests
}
