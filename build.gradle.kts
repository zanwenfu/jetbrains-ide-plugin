import com.github.jk1.license.filter.DependencyFilter
import com.github.jk1.license.filter.LicenseBundleNormalizer


plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "1.8.21"
    id("jacoco")
    id("org.jetbrains.intellij") version "1.13.3"
    id("com.github.jk1.dependency-license-report") version "2.0"
}

group = "AutoCodeRover"
version = "ACR-1.0"

repositories {
    mavenCentral()
    maven { url = uri("https://cache-redirector.jetbrains.com/maven-central") }
    maven { url = uri("https://plugins.jetbrains.com/maven") }
    maven { url = uri("https://repox.sonarsource.com/maven2") }
    maven {
        url = uri("https://www.jetbrains.com/intellij-repository/releases")
    }
    maven {
        url = uri("https://cache-redirector.jetbrains.com/intellij-dependencies")
    }
}


intellij {
    version.set("2023.1.5") // Match your IntelliJ IDEA version
    type.set("IU") // Target IDE Platform (Community Edition)
    plugins.set(listOf("Kotlin", "Git4Idea", "java", "gradle"))
    sandboxDir.set(project.rootDir.absolutePath + "/.sandbox")
}

dependencies {
    implementation("com.github.gumtreediff:core:4.0.0-beta3")
    implementation("com.github.gumtreediff:client:4.0.0-beta3")
    implementation("com.github.gumtreediff:gen.jdt:4.0.0-beta3")

    implementation("fr.inria.gforge.spoon.labs:gumtree-spoon-ast-diff:1.100") {
        exclude(group = "net.java.dev.jna", module = "jna")
    }

    implementation("com.squareup.okhttp3:okhttp:4.9.2") {
        exclude(group = "org.slf4j", module = "slf4j-api")  // Exclude SLF4J API
        exclude(group = "org.slf4j", module = "slf4j-simple")  // Exclude SLF4J Simple binding
        exclude(group = "org.slf4j", module = "slf4j-log4j12")  // Exclude SLF4J Log4J binding
        exclude(group = "net.java.dev.jna", module = "jna")
    }
    implementation("com.squareup.okhttp3:okhttp-sse:4.9.2") {
        exclude(group = "org.slf4j", module = "slf4j-api")
        exclude(group = "net.java.dev.jna", module = "jna")
    }
    implementation("org.json:json:20220320")
    implementation(kotlin("stdlib"))

    implementation("org.sonarsource.api.plugin:sonar-plugin-api:10.11.0.2468") {
        exclude(group = "org.slf4j", module = "slf4j-api")  // Exclude SLF4J API
        exclude(group = "net.java.dev.jna", module = "jna")
    }
    implementation("org.sonarsource.sonarlint.core:sonarlint-core:10.3.0.78427") {
        exclude(group = "org.slf4j", module = "slf4j-api")  // Exclude SLF4J API
        exclude(group = "org.slf4j", module = "slf4j-simple")  // Exclude SLF4J Simple binding
        exclude(group = "net.java.dev.jna", module = "jna")
    }

    // JUnit 5 dependencies
    testImplementation("org.junit.jupiter:junit-jupiter-api:5.8.1")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.8.1")

    // Kotlin test dependencies
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")

    // Mocking framework
    testImplementation("org.mockito:mockito-core:4.11.0")

//    implementation("com.jetbrains.intellij.idea:ideaIC:2024.2")
//    implementation("com.jetbrains.intellij.idea:ideaIC:2024.2:projectModel")
}


java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17)) // JDK 17
    }
}

sourceSets {
    main {
        resources {
            srcDir("src/main/resources")
        }
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test) // Ensure tests are run before generating the report
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
    classDirectories.setFrom(
        fileTree("${buildDir}/classes/kotlin/main").apply {
            exclude("**/generated/**")
        }
    )
    sourceDirectories.setFrom(files("src/main/kotlin"))
    executionData.setFrom(fileTree(buildDir).include("jacoco/test.exec"))

}


tasks {
    withType<JavaCompile> {
        sourceCompatibility = "17"
        targetCompatibility = "17"
    }
    withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
        kotlinOptions.jvmTarget = "17"
    }

    patchPluginXml {
        sinceBuild.set("231")
        untilBuild.set("242.*")
    }

    named<Copy>("processResources") {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }

    withType<ProcessResources> {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }

    test {
        useJUnitPlatform()
    }

    prepareSandbox {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE  // or DuplicatesStrategy.WARN
        from(configurations.runtimeClasspath) {
            into("${intellij.pluginName.get()}/lib")
        }
    }


    register<Jar>("fatJar") {
        archiveBaseName.set("openIDE-ACR")
        archiveVersion.set("1.0")
        destinationDirectory.set(file("$buildDir/fat-jar"))

        // Include compiled classes
        from(sourceSets["main"].output)

        // Include dependencies (Kotlin runtime and others)
        dependsOn("build")
        from(configurations.runtimeClasspath.get().map { file ->
            if (file.isDirectory) file else zipTree(file)
        })

        // Exclude signing files to prevent invalid signature errors
        exclude("META-INF/*.RSA", "META-INF/*.SF", "META-INF/*.DSA")

        // Set duplicates handling strategy
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }

    runIde {
//        ideDir.set(file("C:/Program Files/JetBrains/PyCharm 2024.2.1/"))
        autoReloadPlugins.set(true) // Optional: Enables auto-reloading of plugins in development mode
    }

    licenseReport {
        outputDir = file("$buildDir/reports/licenses").toString() // Default is "$buildDir/reports/licenses"
        configurations = listOf("runtimeClasspath").toTypedArray() // Specify the configurations to analyze
        renderers = listOf(
            com.github.jk1.license.render.JsonReportRenderer(), // JSON format
            com.github.jk1.license.render.XmlReportRenderer()  // HTML format
        ).toTypedArray()
        filters = arrayOf<DependencyFilter>(LicenseBundleNormalizer())
//        importers = [new XmlReportImporter('Front End', new File(projectDir, 'front_end.xml'))]
    }

}