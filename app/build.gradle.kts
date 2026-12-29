plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mykboard"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.mykboard"
        minSdk = 34
        targetSdk = 36
        versionCode = 14
        versionName = "0.9.3"
    }
    buildTypes {
        release {
            // The key Android's tools make on each computer. It is enough for your own phone; to hand out the app, use a key of its own.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies { testImplementation("junit:junit:4.13.2") }

tasks.withType<Test> {
    // -Psentences=DIR and -Pglides=FILE switch on SentenceTest and GlideReplayTest.
    for (name in listOf("sentences", "glides")) providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
    testLogging { showStandardStreams = true }
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
}
