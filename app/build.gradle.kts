plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.example.procam"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.procam"
        minSdk = 29
        targetSdk = 35
        versionCode = (project.findProperty("procamVersionCode") as? String)?.toIntOrNull() ?: 6
        versionName = (project.findProperty("procamVersionName") as? String) ?: "0.6"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":camera-core"))
    val camerax = "1.4.1"
    listOf("core", "camera2", "lifecycle", "video", "view", "extensions").forEach {
        implementation("androidx.camera:camera-$it:$camerax")
    }
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
}
