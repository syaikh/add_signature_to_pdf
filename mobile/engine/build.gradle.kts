plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.pdfbox)
    testImplementation(libs.junit)
}

// Parity tests may read sample PDFs from the repo's input/ folder
// (git-ignored); tests skip themselves when the fixtures are absent.
tasks.withType<Test> {
    systemProperty("fixtures.dir", rootProject.projectDir.resolve("../input").absolutePath)
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
