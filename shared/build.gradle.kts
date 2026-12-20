import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    android {
        namespace = "app.shiori.shared"
        compileSdk = 37
        minSdk = 26
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    // 将来のデスクトップ版の土台。今はテストの実行にも使う
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.ui)
            api(libs.compose.material3)
            api(libs.lifecycle.viewmodel.compose)
            api(libs.lifecycle.runtime.compose)
            api(libs.coroutines.core)
            api(libs.room.runtime)
            api(libs.sqlite.bundled)
            implementation(libs.datastore.preferences)
            implementation(libs.navigation.compose)
            implementation(libs.coil.compose)
            // 同期で送る内容をJSONにする
            implementation(libs.serialization.json)
        }
        // AndroidとデスクトップはどちらもJVMなので、通信とHTML解析はここで共有する
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
            dependencies {
                implementation(libs.okhttp)
                implementation(libs.jsoup)
                implementation(libs.readability)
                implementation(libs.serialization.json)
                implementation(libs.coil.network.okhttp)
            }
        }
        androidMain {
            dependsOn(jvmSharedMain)
            dependencies {
                implementation(libs.activity.compose)
                // Googleでログインし、Googleドライブを使う許可をもらう
                implementation(libs.play.services.auth)
            }
        }
        jvmMain.get().dependsOn(jvmSharedMain)
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspJvm", libs.room.compiler)
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

// デスクトップ版（Rust）と同じ例で試す。例だけを直したときも、テストをやり直す
tasks.withType<Test>().configureEach {
    val spec = rootDir.resolve("sync-spec")
    inputs.dir(spec)
    systemProperty("shiori.spec", spec.path)
}
