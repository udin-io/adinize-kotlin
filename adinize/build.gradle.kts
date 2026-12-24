import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.maven.publish)
}

android {
    namespace = "io.udin.adinize"
    compileSdk = 36

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        // The one place the version is written, for the user agent too.
        buildConfigField("String", "VERSION", "\"${libs.versions.adinize.get()}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        // Android plugins before 7.4 can't read our Java 17 classes.
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.all { it.systemProperty("adinize.version", libs.versions.adinize.get()) }
    }
}

kotlin {
    coreLibrariesVersion = libs.versions.kotlinStdlib.get()
    compilerOptions {
        val target = KotlinVersion.fromVersion(libs.versions.kotlinTarget.get())
        languageVersion.set(target)
        apiVersion.set(target)
        jvmTarget.set(JvmTarget.JVM_11)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(libs.installreferrer)

    testImplementation(libs.junit)
    // Android's own org.json is a stub on the JVM; the real one runs the tests.
    testImplementation(libs.org.json)
}

mavenPublishing {
    configure(AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = true))
    publishToMavenCentral()
    signAllPublications()
    coordinates("io.udin", "adinize", libs.versions.adinize.get())

    pom {
        name.set("Adinize for Android")
        description.set("Opens your Android app on the screen an Adinize smart link names, at a tap and at first launch.")
        inceptionYear.set("2026")
        url.set("https://github.com/udin-io/adinize-kotlin")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://github.com/udin-io/adinize-kotlin/blob/main/LICENSE")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("udin-io")
                name.set("Udin LLC")
                url.set("https://udin.io")
                organization.set("Udin LLC")
                organizationUrl.set("https://udin.io")
            }
        }
        scm {
            url.set("https://github.com/udin-io/adinize-kotlin")
            connection.set("scm:git:https://github.com/udin-io/adinize-kotlin.git")
            developerConnection.set("scm:git:ssh://git@github.com/udin-io/adinize-kotlin.git")
        }
    }
}

// Say what is wrong before any task runs. Without this, Gradle signs or
// uploads part of the way and fails with its own message.
gradle.taskGraph.whenReady {
    val publishing = allTasks.filterIsInstance<AbstractPublishToMaven>()
    if (publishing.isEmpty()) return@whenReady

    fun blank(property: String) = providers.gradleProperty(property).orNull.isNullOrBlank()
    val uploading = publishing.any { it.name.endsWith("ToMavenCentralRepository") }
    val missing = buildList {
        val keyRing = listOf("signing.keyId", "signing.password", "signing.secretKeyRingFile")
        if (blank("signingInMemoryKey") && keyRing.any(::blank)) add("signingInMemoryKey")
        if (uploading) {
            addAll(listOf("mavenCentralUsername", "mavenCentralPassword").filter(::blank))
        }
    }
    if (missing.isNotEmpty()) {
        throw GradleException(
            "Nothing was published. Missing: ${missing.joinToString()}. README.md, \"Release\", says how to set each one.",
        )
    }
    // A release can't be taken back, so it comes from committed code only.
    if (uploading) {
        val changes = providers.exec { commandLine("git", "status", "--porcelain") }.standardOutput.asText.get()
        if (changes.isNotBlank()) {
            throw GradleException("Nothing was published. Commit or remove your changes first:\n$changes")
        }
    }
}
