plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.kotlin)
    alias(libs.plugins.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.compose)
}
android {
    namespace = "org.lockdown"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "org.lockdown"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        // For everyday use on your own phone. Runs at release speed and updates an installed debug build in place.
        create("daily") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    buildFeatures.compose = true
    testOptions.unitTests.isIncludeAndroidResources = true
}
kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
dependencies {
    implementation(platform(libs.composeBom))
    implementation(libs.activity)
    implementation(libs.material)
    implementation(libs.glance)
    implementation(libs.icons)
    implementation(libs.biometric)
    androidTestImplementation(platform(libs.composeBom))
    androidTestImplementation(libs.uitest)
    androidTestImplementation(libs.runner)
    debugImplementation(libs.uimanifest)
    implementation(libs.json)
    implementation(libs.room)
    ksp(libs.roomCompiler)
    implementation(libs.hilt)
    ksp(libs.hiltCompiler)
    implementation(libs.store)
    testImplementation(libs.robolectric)
    testImplementation(libs.turbine)
    testImplementation(libs.junit)
}
