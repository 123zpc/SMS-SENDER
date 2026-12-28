plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.smsagent"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.smsagent"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "1.3.2"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val roomVersion = "2.8.4"
    val workVersion = "2.11.2"

    implementation("com.google.android.material:material:1.14.0")
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("androidx.room:room-runtime:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")
    implementation("androidx.work:work-runtime:$workVersion")
    implementation("com.github.QWEA0:liquidglass:v2.0.11")
}
