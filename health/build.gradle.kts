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
    // Health is pure JVM: preflight checks, the fault registry, and
    // monitors take suppliers, never FTC hardware types. The core
    // types (Clock) are part of this module's public API, and so are
    // the logger types faults mirror into — core already re-exports
    // logger, but both are declared so the dependency is explicit.
    // The dashboard HealthPage lives in :ftc (which depends on this
    // module), never the other way around.
    api(project(":core"))
    api(project(":logger"))

    // Kotlin types appear in the public API (the DSL in
    // HealthExtensions.kt), so the stdlib must be visible to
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
            artifactId = "health"
            version = project.version.toString()

            afterEvaluate {
                from(components["java"])
            }
        }
    }
}
