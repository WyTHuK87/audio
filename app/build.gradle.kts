plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.wl"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.wl"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { 
    implementation(files("libs/libv2ray.aar"))
    implementation("org.yaml:snakeyaml:2.2")
 }
