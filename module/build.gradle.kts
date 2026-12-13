plugins {
    id("com.android.application") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
}

val output = file(providers.gradleProperty("windowdeckOutput").get())
layout.buildDirectory.set(output.resolve("gradle"))

android {
    namespace = "io.github.xitc.windowdeck"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = providers.gradleProperty("windowdeckApplicationId").get()
        minSdk = 35
        targetSdk = 35
        versionCode = providers.gradleProperty("windowdeckVersionCode").get().toInt()
        versionName = providers.gradleProperty("windowdeckVersionName").get()
    }

    buildFeatures {
        compose = true
    }

    lint {
        baseline = file("lint-baseline.xml")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets.named("main") {
        manifest.srcFile(output.resolve("AndroidManifest.xml"))
        java.setSrcDirs(listOf("src", output.resolve("gen")))
        res.setSrcDirs(listOf("res"))
        assets.setSrcDirs(listOf("assets"))
    }
}

dependencies {
    compileOnly(files(providers.gradleProperty("windowdeckXposedApi").get()))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("io.github.itoseo:coui:0.0.1-alpha24")
}
