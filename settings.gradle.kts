pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven {
            url = uri(providers.gradleProperty("mavenCentralMirror").orElse("https://repo1.maven.org/maven2").get())
        }
        mavenCentral()
    }
}
rootProject.name = "ULTIMATE_MESSAGING"
include(":app")
include(":core-pdu")
include(":core-security")
include(":feature-messages")
include(":feature-lab")
include(":feature-privileged")
include(":feature-about")
include(":feature-call")
include(":feature-special-sms")