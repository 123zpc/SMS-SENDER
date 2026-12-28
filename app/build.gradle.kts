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
        versionCode = 11
        versionName = "1.3.3"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 发布签名：密钥库由 CI 从 GitHub Secrets 还原，密码等走环境变量；
    // 未配置时 release 构建会因缺少签名失败，debug 构建不受影响。
    signingConfigs {
        create("release") {
            val keystoreFile = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storeType = "pkcs12"
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
        }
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
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.github.QWEA0:liquidglass:v2.0.11")
}
