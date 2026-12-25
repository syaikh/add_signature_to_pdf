// Minimal java.awt replacement classes for Android (which ships no java.awt
// beyond java.awt.font). PDFBox references java.awt.geom/image on its normal
// code paths; these stubs are compiled into the APK so those references
// resolve at runtime.
//
// Compiled with --release 8: that is the only javac mode that accepts
// sources in the java.* namespace (JDK 9+ modules reject them otherwise).
// On the JVM (engine tests) the platform's real java.awt classes win via
// parent-first class loading, so this module is only consumed by :app.
plugins {
    `java-library`
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    options.encoding = "UTF-8"
}
