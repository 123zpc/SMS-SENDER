plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.smsagent"
    compileSdk = 36

    // 版本号只从 tag 来（BlueLink 模式）：发版只打 tag，不改代码。
    // CI 在 tag 构建时把 tag 传进来（APP_VERSION，如 v1.3.4），取掉 v
    // 当 versionName；versionCode 由版本号算出（主*1000000 + 次*1000 + 修订）。
    // 分支构建没有 tag，版本号就是 dev——debug 包本来也不发版。
    val appVersionTag = System.getenv("APP_VERSION")?.trim().orEmpty()
    val appVersionParts = appVersionTag.removePrefix("v").removePrefix("V")
        .split(".").mapNotNull { it.toIntOrNull() }
    val appVersionName = if (appVersionParts.size == 3) appVersionParts.joinToString(".") else "dev"
    val appVersionCode = if (appVersionParts.size == 3) {
        appVersionParts[0] * 1_000_000 + appVersionParts[1] * 1_000 + appVersionParts[2]
    } else {
        1
    }

    defaultConfig {
        applicationId = "com.smsagent"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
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
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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
    implementation("org.mozilla:rhino:1.8.1")
    testImplementation("junit:junit:4.13.2")
}
