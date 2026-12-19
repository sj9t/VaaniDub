plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    compileOnly(libs.onnxruntime)

    testImplementation(libs.junit)
    testImplementation(libs.onnxruntime)
}

tasks.test {
    val reqReal = System.getProperty("vaanidub.requireRealModel")
        ?: System.getenv("VAANIDUB_REQUIRE_REAL_MODEL")
        ?: "false"
    systemProperty("vaanidub.requireRealModel", reqReal)
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}
