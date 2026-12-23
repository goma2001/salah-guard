import java.util.Properties
import java.io.File
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// إعدادات توقيع الإصدار خارج الريبو دائمًا: ملف keystore.properties محلي
// (مستبعد في .gitignore) أو متغير بيئة يشير إليه. من دونه يُبنى التطبيق
// غير موقّع بمفتاح الإصدار، وهو ما يحتاجه أي مطور آخر للتجربة.
val keystorePropsFile = listOfNotNull(
    System.getenv("SALAH_GUARD_KEYSTORE_PROPS")?.let { file(it) },
    File(rootDir, "keystore.properties"),
    file("/home/hatch/workspace/keystores/salah-guard-release.properties")
).firstOrNull { it.exists() } ?: File(rootDir, "keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) FileInputStream(keystorePropsFile).use { load(it) }
}

android {
    namespace = "com.goma.salahguard"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.goma.salahguard"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.3.0"
    }
    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystorePropsFile.exists()) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test> {
    jvmArgs("-Djava.net.preferIPv4Stack=true")
    systemProperty("java.net.preferIPv4Stack", "true")
}
