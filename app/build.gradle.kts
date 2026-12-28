plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"
}

val releasePassword = providers.fileContents(
    rootProject.layout.projectDirectory.file(".signing/password"),
).asText.orNull?.trim()

val buildNumber = providers.gradleProperty("johnBuildNumber").map { it.toInt() }.getOrElse(0)

android {
    namespace = "app.john.clinical"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.john.clinical"
        minSdk = 26
        targetSdk = 35
        versionCode = 1 + buildNumber
        versionName = providers.gradleProperty("johnVersionName").getOrElse("1.0.$buildNumber")
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    if (providers.gradleProperty("cloudPreview").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".preview"
            manifestPlaceholders["appLabel"] = "John App Preview"
        }
    }

    if (!releasePassword.isNullOrEmpty()) {
        val localRelease = signingConfigs.create("localRelease") {
            storeFile = rootProject.file(".signing/john-app.p12")
            storeType = "PKCS12"
            storePassword = releasePassword
            keyAlias = "john-app"
            keyPassword = releasePassword
        }
        buildTypes.getByName("release").signingConfig = localRelease
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    val markwonVersion = "4.6.2"
    implementation("io.noties.markwon:core:$markwonVersion")
    implementation("io.noties.markwon:editor:$markwonVersion")
    implementation("io.noties.markwon:ext-strikethrough:$markwonVersion")
    implementation("io.noties.markwon:ext-tables:$markwonVersion")
    implementation("io.noties.markwon:ext-tasklist:$markwonVersion")
    testImplementation("junit:junit:4.13.2")
}

// Keep synthetic JVM measurements in the Android workflow log.
tasks.withType<Test>().configureEach {
    testLogging.showStandardStreams = true
}
