import java.util.Properties

// release版の署名。鍵とパスワードはプロジェクトの外（ホームの .shiori-signing）に置き、
// tools/make-release-key.ps1 で作る。ない間は署名なしのAPKになる
val releaseSigning = File(System.getProperty("user.home"), ".shiori-signing/signing.properties")

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "app.shiori.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.shiori.bookmark"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
    }
    signingConfigs {
        if (releaseSigning.isFile) {
            create("release") {
                val p = Properties().apply { releaseSigning.inputStream().use(::load) }
                storeFile = File(releaseSigning.parentFile, p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.activity.compose)
}
