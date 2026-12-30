plugins {
    id("com.android.application")
}

android {
    namespace = "com.greckatube.app"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.greckatube.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 7
        versionName = "1.6"
        ndk {
            abiFilters.add("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("greckatube.keystore")
            storePassword = "greckatube"
            keyAlias = "greckatube"
            keyPassword = "greckatube"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Если приватного ключа нет (например, в CI без секрета) — подписываем debug-ключом.
            signingConfig = if (file("greckatube.keystore").exists()) {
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

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    // AAPT по умолчанию выкидывает каталоги, начинающиеся с "_" (а в uBlock это _locales).
    // Без _locales манифест с __MSG_...__ становится невалидным.
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview:162.0.20261218144139")
}
