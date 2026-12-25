import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 正式签名信息从本地 local.properties 读取（不入库）
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.bgpower"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.bgpower"
        minSdk = 31
        targetSdk = 36
        versionCode = 12
        versionName = "2.2"
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            val path = localProps.getProperty("keystore.file")
            val ks = if (path.isNullOrBlank()) null else rootProject.file(path)
            if (ks != null && ks.exists()) {
                storeFile = ks
                storePassword = localProps.getProperty("keystore.storePassword")
                keyAlias = localProps.getProperty("keystore.keyAlias")
                keyPassword = localProps.getProperty("keystore.keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 本机有正式 keystore 时 debug 也用正式签名，方便覆盖安装正式版
            if (signingConfigs.getByName("release").storeFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (signingConfigs.getByName("release").storeFile != null)
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// 与本机其他项目一致：允许使用缓存中较新的 androidx 依赖
tasks.withType<com.android.build.gradle.internal.tasks.CheckAarMetadataTask>().configureEach {
    enabled = false
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // 液态玻璃 UI（AGSL 折射/模糊，随系统浅色/深色自适应取色）
    implementation("com.github.styropyr0:PrismalAGSL:v1.0.7")
}
