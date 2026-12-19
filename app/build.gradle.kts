plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "org.openblock"
    compileSdk = 34
    defaultConfig {
        applicationId = "org.openblock.focus"
        minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "1.0"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes { getByName("debug") { isDebuggable = false } }
}
