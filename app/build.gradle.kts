plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.trailcompanion.vn"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.trailcompanion.vn"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "1.5 (OBD tester)"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Cho phép đóng gói nhanh APK release thử nghiệm bằng debug signing nếu chưa gắn keystore riêng
            signingConfig = signingConfigs.getByName("debug")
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
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    // Coroutines & JSON Serialization
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)

    // Bản đồ OpenStreetMap (osmdroid 2D nhẹ cho mọi dòng máy Android)
    implementation(libs.osmdroid.android)

    // [MODULE CHỪA SẴN] MapLibre Android SDK (3D Vector/Raster cho máy cấu hình khá-mạnh)
    // Khi cần bật thử nghiệm song song với osmdroid, bỏ comment dòng dưới:
    // implementation("org.maplibre.gl:android-sdk:11.5.1")

    // MQTT Client cho chia sẻ vị trí nhóm theo Mã phòng (kết hợp mã hóa AES-256-GCM)
    implementation(libs.paho.mqtt.client)

    // CameraX chụp ảnh hành trình + gắn EXIF GPS/Cao độ
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.exifinterface)
    implementation(libs.coil.compose)

    // AI On-Device nhận diện vật thể trong ảnh chụp (chạy offline không cần sóng 4G)
    implementation(libs.mlkit.image.labeling)

    // Định vị GPS độ chính xác cao
    implementation(libs.play.services.location)

    testImplementation(libs.junit)
}
