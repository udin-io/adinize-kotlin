buildscript {
    dependencies {
        classpath("com.android.tools.build:gradle:${providers.gradleProperty("agpVersion").get()}")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:${providers.gradleProperty("kotlinVersion").get()}")
    }
    repositories {
        google()
        mavenCentral()
    }
}
