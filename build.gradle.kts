import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = "com.github.codex"
version = "0.1.10"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// 로컬 IntelliJ가 있으면 그것으로, 없으면 Community 배포본을 내려받아 빌드한다.
val platformLocalPath = providers.gradleProperty("platformLocalPath").orNull.orEmpty()
val platformVersion = providers.gradleProperty("platformVersion").get()

dependencies {
    intellijPlatform {
        if (platformLocalPath.isNotBlank() && file(platformLocalPath).exists()) {
            local(platformLocalPath)
        } else {
            intellijIdeaCommunity(platformVersion)
        }
        testFramework(TestFrameworkType.Bundled)
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

intellijPlatform {
    instrumentCode = false

    pluginConfiguration {
        ideaVersion {
            sinceBuild = "222"
            untilBuild = provider { null }
        }
    }

    buildSearchableOptions = false
}

tasks {
    withType<JavaCompile> {
        options.release.set(11)
    }

    patchPluginXml {
        sinceBuild.set("222")
        untilBuild.set("")
    }
}
