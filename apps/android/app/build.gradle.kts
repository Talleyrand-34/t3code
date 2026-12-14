plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "com.t3tools.peer"
  compileSdk = 35

  defaultConfig {
    applicationId = "com.t3tools.peer"
    minSdk = 26
    targetSdk = 35
    versionCode = 1
    versionName = "0.1.0"
  }

  buildTypes {
    release {
      isMinifyEnabled = false
    }
  }

  signingConfigs {
    getByName("debug") {
      // The debug keystore is per machine, so a build on another box signs with
      // a different key and cannot install over the first one. The build lane
      // passes the key it wants signed with.
      val keystore = providers.gradleProperty("debugKeystore").orNull
      if (keystore != null) {
        // `file` resolves against this module, so an absolute path is used as it
        // is given and a relative one against the repository root.
        storeFile = file(keystore).takeIf { it.exists() } ?: rootProject.file(keystore)
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  kotlin {
    compilerOptions {
      jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
  }

  buildFeatures {
    compose = true
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.process)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.okhttp)
  implementation(libs.androidx.security.crypto)

  testImplementation(libs.junit)
  // The Android framework stubs org.json out, so the real one stands in for it.
  testImplementation(libs.json)

  debugImplementation(libs.androidx.compose.ui.tooling)
}
