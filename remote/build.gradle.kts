plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

val ciVersionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
val ciVersionName = System.getenv("VERSION_NAME") ?: "0.1-dev"

android {
  namespace = "no.kianosh.kiaplay.remote"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "no.kianosh.kiaplay.remote"
    minSdk = 26
    targetSdk = 36
    versionCode = ciVersionCode
    versionName = ciVersionName
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH")
      if (keystorePath != null) {
        storeFile = file(keystorePath)
        storePassword = System.getenv("STORE_PASSWORD")
        keyAlias = System.getenv("KEY_ALIAS") ?: "launcher"
        keyPassword = System.getenv("KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    release {
      // The ADB code finds Conscrypt and BouncyCastle by reflection, so no shrinking here.
      isMinifyEnabled = false
      signingConfig = if (System.getenv("KEYSTORE_PATH") != null) {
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
  }
  packaging {
    resources {
      excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF", "/META-INF/*.version")
    }
  }
  lint {
    // Vendored third-party sources use a few private/reflective APIs on purpose.
    abortOnError = false
    checkReleaseBuilds = false
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.annotation)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.bcprov)
  implementation(libs.bcpkix)
  implementation(libs.conscrypt.android)
  implementation(libs.mlkit.text)
}
