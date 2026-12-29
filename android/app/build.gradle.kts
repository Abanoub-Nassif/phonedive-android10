import java.util.Properties

plugins { id("com.android.application") }

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localStr(key: String): String =
    (localProps.getProperty(key) ?: "").replace("\\", "\\\\").replace("\"", "\\\"")

android {
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
    testOptions { unitTests.isIncludeAndroidResources = true }
    namespace = "app.phonedive"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.phonedive"
        minSdk = 29
        targetSdk = 36
        versionCode = 35
        versionName = "1.3.3"
        // Phones only. The x86 libraries are for emulators and added more than 110 MB.
        // CI runs the app on x86_64 emulators, so a test build can ask for that ABI alone:
        //   ./gradlew :app:assembleRelease -PtestAbis=x86_64
        // Normal builds keep the two arm ABIs below.
        val testAbis = (project.findProperty("testAbis") as String?)
            ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        ndk { abiFilters += (testAbis ?: listOf("arm64-v8a", "armeabi-v7a")) }
        buildConfigField("String", "SEED_GEMINI_KEY", "\"${localStr("phonedive.gemini.key")}\"")
        buildConfigField("String", "SEED_DEEPSEEK_KEY", "\"${localStr("phonedive.deepseek.key")}\"")
    }
    // People download the APK directly, so compress the libraries and the code inside it.
    packaging {
        jniLibs.useLegacyPackaging = true
        dex.useLegacyPackaging = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val releaseStorePath = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() && file(it).exists() }
    signingConfigs {
        if (releaseStorePath != null) {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD") ?: ""
            }
        }
    }
    buildTypes {
        release {
            // Never package developer credentials in a distributable build.
            buildConfigField("String", "SEED_GEMINI_KEY", "\"\"")
            buildConfigField("String", "SEED_DEEPSEEK_KEY", "\"\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.browser:browser:1.10.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
