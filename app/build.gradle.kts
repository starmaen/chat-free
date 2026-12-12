plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.star.chatfree"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.star.chatfree"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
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
        buildConfig = true
    }

    // نسختان من نفس الكود: Chat Free (toolxz + أدوات) وFreebuff (تطبيق ويب خفيف بلا جسر أدوات).
    flavorDimensions += "site"
    productFlavors {
        create("toolxz") {
            dimension = "site"
            buildConfigField("String", "START_URL", "\"https://www.toolxz.com/chat\"")
            buildConfigField("String", "HOSTS", "\"toolxz.com\"")
            buildConfigField("boolean", "TOOLS", "true")
            resValue("string", "app_name", "Chat Free")
        }
        create("freebuff") {
            dimension = "site"
            applicationIdSuffix = ".freebuff"
            buildConfigField("String", "START_URL", "\"https://freebuff.com/\"")
            buildConfigField("String", "HOSTS", "\"freebuff.com\"")
            buildConfigField("boolean", "TOOLS", "false")
            resValue("string", "app_name", "Freebuff")
        }
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.11.0")
}
