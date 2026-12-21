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
    namespace = "com.rmsftc.utils.ftc"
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
    // The core types are part of this module's public API.
    api(project(":core"))
    compileOnly(libs.pedropathing.core)

    // The telemetry types are part of this module's public API.
    api(project(":telemetry"))

    // The health types are part of this module's public API (the
    // dashboard HealthPage displays a HealthSystem). Health itself
    // stays pure JVM and never depends back on :ftc.
    api(project(":health"))

    // The power types are part of this module's public API (the
    // dashboard PowerPage / LoopSchedulerPage display a
    // PowerSystem). Power itself stays pure JVM and never depends
    // back on :ftc.
    api(project(":power"))

    // Kotlin types appear in the public API, so the stdlib must reach consumers.
    api(kotlin("stdlib"))

    // Provided by the host robot app at runtime. Compile against the same
    // version the consuming Quickstart uses; never use implementation here.
    compileOnly(libs.bundles.ftc)

    implementation(libs.sloth)

    implementation(libs.jnanoid)

    testImplementation(libs.junit.jupiter)
    // FusedLocalizer tests implement Pedro's Localizer directly.
    testImplementation(libs.pedropathing.core)
    testImplementation(libs.bundles.ftc)
    // Fake hardware for unit tests. Test-only: never implementation/api.
    testImplementation(project(":test-utils"))
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = project.group.toString()
            artifactId = "ftc"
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
