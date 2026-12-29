import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

fun loadPropertiesIfExists(file: java.io.File): Properties = Properties().apply {
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val localProps = loadPropertiesIfExists(rootProject.file("local.properties"))
val secretProps = loadPropertiesIfExists(rootProject.file("secrets/android/local.secrets.properties"))

fun localPropOrSecretOrEnv(key: String): String {
    return listOf(
        localProps.getProperty(key),
        secretProps.getProperty(key),
        System.getenv(key),
    ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
}

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

val kakaoNativeAppKey = escapeBuildConfigString(localPropOrSecretOrEnv("KAKAO_NATIVE_APP_KEY"))
val dataManifestUrl = escapeBuildConfigString(localPropOrSecretOrEnv("DATA_MANIFEST_URL"))

val appVersionCode = 1
val appVersionName = "1.0.0"

android {
    namespace = "com.darkkaiser.jeonnamculturemap"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.darkkaiser.jeonnamculturemap"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "KAKAO_NATIVE_APP_KEY", "\"$kakaoNativeAppKey\"")
        buildConfigField("String", "DATA_MANIFEST_URL", "\"$dataManifestUrl\"")

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

fun registerNamedApkCopyTask(buildType: String): TaskProvider<Task> {
    val taskSuffix = buildType.replaceFirstChar { it.uppercaseChar() }
    val moduleName = project.name
    val rootName = rootProject.name
    val apkDirProvider = layout.buildDirectory.dir("outputs/apk/$buildType")
    val namedApkFileName = "$rootName-v$appVersionName-b$appVersionCode.apk"

    return tasks.register("createNamed${taskSuffix}Apk") {
        group = "build"
        description = "Copies the $buildType APK to $namedApkFileName without modifying the original output."
        doLast {
            val apkDir = apkDirProvider.get().asFile
            val sourceApk = listOf(
                apkDir.resolve("$moduleName-$buildType.apk"),
                apkDir.resolve("$moduleName-$buildType-unsigned.apk"),
            ).firstOrNull { it.isFile }
                ?: run {
                    logger.warn("Source APK not found in: ${apkDir.absolutePath}")
                    return@doLast
                }

            val targetApk = apkDir.resolve(namedApkFileName)
            sourceApk.copyTo(targetApk, overwrite = true)
            logger.lifecycle("Named APK created: ${targetApk.absolutePath}")
        }
    }
}

val createNamedDebugApk = registerNamedApkCopyTask("debug")
val createNamedReleaseApk = registerNamedApkCopyTask("release")

tasks.matching { it.name == "assembleDebug" }.configureEach {
    finalizedBy(createNamedDebugApk)
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(createNamedReleaseApk)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.kakao.map.sdk)
    implementation(libs.play.services.location)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
