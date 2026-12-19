plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
        // :core runs on Android 10 (API 29): only allow JDK 8 library calls, so Java 9+ methods (e.g. InputStream.readNBytes)
        // fail the build here instead of throwing NoSuchMethodError on the phone.
        freeCompilerArgs.add("-Xjdk-release=8")
    }
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnit()
}
