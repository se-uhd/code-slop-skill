pluginManagement {
    includeBuild("build-logic")
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        // ADR-014 the files of ai-slop-skill at the commit that config/writing-rules.toml pins, which the sync of the
        // writing rules copies and dependency verification checks
        exclusiveContent {
            forRepository {
                ivy {
                    name = "aiSlopSkill"
                    url = uri("https://raw.githubusercontent.com/se-uhd/ai-slop-skill")
                    patternLayout { artifact("[revision]/plugins/ai-slop/shared/[artifact].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("se-uhd.ai-slop-skill") }
        }
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "code-slop-skill"

include("cli", "models", "detekt")
