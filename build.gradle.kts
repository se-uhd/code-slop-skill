import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}

val javaVersion = libs.versions.java.get()

subprojects {
    apply(plugin = "org.jetbrains.kotlin.jvm")

    extensions.configure<KotlinJvmProjectExtension> {
        jvmToolchain(javaVersion.toInt())
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(javaVersion))
            allWarningsAsErrors.set(true)
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }
}
