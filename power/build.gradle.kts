import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    kotlin("jvm")
    `maven-publish`
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_1_8
    }
}

dependencies {
    // Power is pure JVM: brownout detection, current budgeting, the
    // loop-time profiler, and the hardware scheduler take suppliers
    // and Runnables, never FTC hardware types. The core types
    // (Clock) are part of this module's public API, and so are the
    // logger types transitions are logged through — core already
    // re-exports logger, but both are declared so the dependency is
    // explicit. The dashboard PowerPage / LoopSchedulerPage live in
    // :ftc (which depends on this module), never the other way
    // around.
    api(project(":core"))
    api(project(":logger"))

    // Kotlin types appear in the public API (the DSL in
    // PowerExtensions.kt), so the stdlib must be visible to
    // consumers too. kotlin("stdlib") follows the plugin version.
    api(kotlin("stdlib"))

    testImplementation(libs.junit.jupiter)
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("release") {
            groupId = project.group.toString()
            artifactId = "power"
            version = project.version.toString()

            afterEvaluate {
                from(components["java"])
            }
        }
    }
}
