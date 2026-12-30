import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// 公开的 OAuth App Client ID（设备码流程不需要 secret），可用环境变量或 gradle 属性覆盖
val clientId: String = (System.getenv("MOBILEGH_CLIENT_ID")
    ?: providers.gradleProperty("mobilegh.clientId").orNull)?.takeIf { it.isNotBlank() } ?: "Ov23litcWlPUB3KqPlQ2"

/**
 * OAuth App 的注册页地址。
 * 用数字 app id，因为 /settings/applications/<client_id>/beta 会 404（实测跳「Uh oh!」）。
 * 这个页面就是「Token expiration」开关（关掉 = 登录长期有效）所在处。
 */
val clientSettingsUrl: String = (System.getenv("MOBILEGH_CLIENT_SETTINGS_URL")
    ?: providers.gradleProperty("mobilegh.clientSettingsUrl").orNull)?.takeIf { it.isNotBlank() }
    ?: "https://github.com/settings/applications/3890463/beta"

// 发布签名：优先读取 keystore.properties（已被 .gitignore 忽略），
// 也支持用环境变量在 CI 中注入。两者都没有时回退到 debug 签名。
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun prop(key: String, env: String): String? =
    (keystoreProps.getProperty(key) ?: System.getenv(env))?.takeIf { it.isNotBlank() }

val hasReleaseKey = prop("storePassword", "MOBILEGH_STORE_PASSWORD") != null &&
    prop("keyPassword", "MOBILEGH_KEY_PASSWORD") != null

android {
    namespace = "com.mobilegh"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mobilegh"
        minSdk = 26
        targetSdk = 36
        versionCode = 81
        versionName = "0.48.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"$clientId\"")
        buildConfigField("String", "GITHUB_CLIENT_SETTINGS_URL", "\"$clientSettingsUrl\"")
    }

    sourceSets.named("main") {
        resources.srcDir(rootProject.file("Mirror"))
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // 按 ABI 拆分：默认主产物为 arm64-v8a（现代手机），同时产出 32 位与 x86 版本
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    // 必须在 buildTypes 之前创建，否则 buildTypes 里取不到
    if (hasReleaseKey) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(prop("storeFile", "MOBILEGH_STORE_FILE") ?: "release.keystore")
                storePassword = prop("storePassword", "MOBILEGH_STORE_PASSWORD")
                keyAlias = prop("keyAlias", "MOBILEGH_KEY_ALIAS") ?: "mobilegh"
                keyPassword = prop("keyPassword", "MOBILEGH_KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 有发布密钥就用它签名，否则回退到 debug 签名（方便直接安装体验）
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:${libs.versions.okhttp.get()}")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.work:work-testing:2.11.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:${libs.versions.okhttp.get()}")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:${libs.versions.okhttp.get()}")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    implementation(libs.jsoup)
    implementation(libs.commonmark)
    implementation(libs.commonmark.tables)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.androidsvg)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.jgit)
    implementation(libs.lazysodium.android) {
        exclude(group = "net.java.dev.jna", module = "jna")
    }
    implementation(libs.jna.android) {
        artifact { type = "aar" }
    }
    debugImplementation(libs.androidx.compose.ui.tooling)
}
