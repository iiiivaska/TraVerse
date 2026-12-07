import org.gradle.api.tasks.testing.Test

plugins {
    kotlin("jvm")
}

dependencies {
    testImplementation(project(":packages:domain-core"))
    testImplementation(project(":packages:storage"))
    testImplementation(project(":packages:platform-adapters"))
    testImplementation(project(":packages:presentation-core"))
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.sqldelight.sqlite.driver)
    testImplementation(kotlin("test"))
}

tasks.withType<Test>().configureEach {
    System.getProperty("traverse.jni.lib.dir")?.let { dir ->
        jvmArgs("-Djava.library.path=$dir")
        systemProperty("traverse.jni.lib.dir", dir)
    }
    System.getProperty("traverse.jni.lib.path")?.let {
        systemProperty("traverse.jni.lib.path", it)
    }
    systemProperty("traverse.repo.root", rootProject.projectDir.absolutePath)
}
