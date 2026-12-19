import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    kotlin("android")
    `maven-publish`
}

repositories {
    mavenCentral()
    maven("https://repo.dairy.foundation/releases/")
    google()
}

android {
    namespace = "com.rmsftc.utils.test"
    compileSdk = 30

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_1_8
        // FTC SDK 12.0.0 and Sloth/Sinister are compiled with Kotlin 2.4
        // (metadata 2.4.0); this project's compiler is 2.1.20, which reads
        // metadata up to 2.2.0. Without this flag those classes are
        // "incompatible" and the FIR checker crashes reporting them
        // ("source must not be null" in FirIncompatibleClassTypeChecker).
        // This broke the JitPack v0.2.0 build once :ftc gained Kotlin
        // sources (Clock/Daemons/MotorExExtensions); same flag BA uses.
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    // FakeClock implements core's Clock; the core types are part of this
    // module's public API.
    api(project(":core"))

    // Kotlin types may appear in consumer test code; the stdlib must reach
    // consumers, as in :ftc.
    api(kotlin("stdlib"))

    // Provided by the host robot app (and by the consumer's unit-test
    // classpath) at runtime; never use implementation here.
    compileOnly(libs.bundles.ftc)

    // AndroidLogScope mocks android.util.Log with Mockito. Its public API
    // exposes no Mockito types, so compile against it and ship it at
    // runtime only: consumers get it on their test runtime classpath
    // without it leaking into their compile classpath.
    compileOnly(libs.mockito.core)
    runtimeOnly(libs.mockito.core)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.bundles.ftc)
    testImplementation(libs.mockito.core)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = project.group.toString()
            artifactId = "test-utils"
            version = project.version.toString()

            afterEvaluate {
                from(components["release"])
            }
        }
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
