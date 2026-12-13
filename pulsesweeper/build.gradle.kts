plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

android {
    namespace = "com.pulsesweeper"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

dependencies {
    // No runtime dependencies: only the Android framework + Kotlin stdlib.
    testImplementation("junit:junit:4.13.2")
}

// ./gradlew :pulsesweeper:publishToMavenLocal  ->  implementation("com.pulsesweeper:pulsesweeper:1.0.0")
publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.pulsesweeper"
            artifactId = "pulsesweeper"
            version = "1.0.0"
            afterEvaluate {
                from(components["release"])
            }
        }
    }
}
