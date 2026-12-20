plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.scanpdf.a4"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.scanpdf.a4"
        minSdk = 24
        targetSdk = 35
        versionCode = 7
        versionName = "1.6.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    // ML Kit Document Scanner (auto edge detection, perspective correction, filters)
    implementation(libs.mlkit.document.scanner)

    // Image loading, EXIF orientation & SAF DocumentFile support
    implementation(libs.coil.compose)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.documentfile)

    debugImplementation(libs.androidx.ui.tooling)
}

tasks.register<Copy>("archiveDebugApk") {
    val vName = android.defaultConfig.versionName ?: "1.0.0"
    val vCode = android.defaultConfig.versionCode ?: 1
    from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
    into(rootProject.layout.projectDirectory.dir("releases"))
    rename { "ScanPDF-A4-v${vName}-b${vCode}-debug.apk" }
}

tasks.matching { it.name == "assembleDebug" }.configureEach {
    finalizedBy("archiveDebugApk")
}
