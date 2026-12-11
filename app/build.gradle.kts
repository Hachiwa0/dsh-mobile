import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// B3 构建可复现：固定 JDK 21 toolchain（Gradle 8.9 不支持 JDK 25+，README 要求 JDK 21）。
// 注意：compileOptions 保持 17（产出 17 字节码），toolchain 只决定用哪个 JDK 编译，两者并存合法。
kotlin {
    jvmToolchain(21)
}

android {
    namespace = "cloud.chii.dshmobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "cloud.chii.dshmobile"
        minSdk = 29
        targetSdk = 36
        // 版本单一真源：根目录 version.properties（方案 A10）
        val ver = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
        versionCode = ver.getProperty("versionCode").toInt()
        versionName = ver.getProperty("versionName")
    }

    // 签名配置只来自仓库外的 keystore.properties（已被 .gitignore）。
    // configuration 阶段不抛错（debug/CI 无 key 也要能配置通过）；
    // 真正执行 release 打包任务且无签名配置时才失败（A3），不回退 debug 签名。
    // 唯一例外：CI 用 -PallowUnsignedRelease=true 产未签名包（不签名、不兜底）。
    val ksProps = Properties()
    val ksPropsFile = rootProject.file("keystore.properties")
    val allowUnsignedRelease = providers.gradleProperty("allowUnsignedRelease").isPresent
    if (ksPropsFile.exists()) {
        ksPropsFile.inputStream().use { ksProps.load(it) }
    }
    val releaseSigningConfigured = ksPropsFile.exists()

    signingConfigs {
        create("release") {
            if (releaseSigningConfigured) {
                val ksPath = ksProps.getProperty("storeFile")
                    ?: throw GradleException("keystore.properties 缺少 storeFile")
                val ksFile = file(ksPath)
                require(ksFile.exists()) { "keystore 文件不存在：$ksPath" }
                storeFile = ksFile
                storePassword = ksProps.getProperty("storePassword")
                keyAlias = ksProps.getProperty("keyAlias")
                keyPassword = ksProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            } // 否则保持未签名（CI -PallowUnsignedRelease=true 专用）
        }
    }

    gradle.taskGraph.whenReady {
        val runsReleasePackaging = allTasks.any {
            (it.name == "assembleRelease" || it.name == "bundleRelease") && !it.name.contains("Unsigned")
        }
        if (runsReleasePackaging && !releaseSigningConfigured && !allowUnsignedRelease) {
            throw GradleException(
                "keystore.properties 不存在：release 打包需要仓库外的签名配置。" +
                    "请在本仓库根目录创建 keystore.properties（storeFile/storePassword/keyAlias/keyPassword），" +
                    "keystore 文件本身必须放在仓库外（如 ~/.android-keys/）。" +
                    "CI 产未签名包可用 -PallowUnsignedRelease=true。"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true // U7：debug 构建在统计来源切换时打 log（BuildConfig.DEBUG 判断）
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // U10 两栏分界：WindowSizeClass 官方分档（600/840dp）由它提供；版本随 BOM 管理
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended") // 原生图标对齐（IconGauge/IconDatabase/IconCompress…）

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.3.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
