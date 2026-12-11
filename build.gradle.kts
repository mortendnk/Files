import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinBaseExtension
import org.jetbrains.kotlin.gradle.dsl.HasConfigurableKotlinCompilerOptions
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmCompilerOptions

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.parcelize) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
}

// Shared Android configuration. Kept here instead of convention plugins so that every module's
// build file stays short and the whole setup is readable in one place.
object Sdk {
    const val COMPILE = 37
    // libarchive 1.1.7 requires compiling against 37.2.
    const val COMPILE_MINOR = 2
    const val MIN = 26
    const val TARGET = 36
}

subprojects {
    val sharedResourceExcludes = setOf(
        "/DebugProbesKt.bin", "/META-INF/DEPENDENCIES", "/META-INF/{AL2.0,LGPL2.1}",
        "/META-INF/versions/9/OSGI-INF/MANIFEST.MF", "/META-INF/LICENSE.md", "/META-INF/LICENSE-notice.md",
        "/META-INF/NOTICE.md", "/META-INF/INDEX.LIST",
    )
    pluginManager.withPlugin("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = Sdk.COMPILE
            compileSdkMinor = Sdk.COMPILE_MINOR
            defaultConfig {
                minSdk = Sdk.MIN
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                consumerProguardFiles("consumer-rules.pro")
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
                isCoreLibraryDesugaringEnabled = true
            }
            testOptions {
                unitTests.isIncludeAndroidResources = true
                unitTests.isReturnDefaultValues = true
            }
            // Instrumented test APKs of libraries pull in the same jars as the app.
            packaging.resources.excludes += sharedResourceExcludes
            lint {
                warningsAsErrors = false
                abortOnError = true
                checkDependencies = false
                disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
            }
        }
        dependencies.add("coreLibraryDesugaring", libs.desugar.jdk.libs)
    }
    pluginManager.withPlugin("com.android.application") {
        extensions.configure<ApplicationExtension> {
            compileSdk = Sdk.COMPILE
            compileSdkMinor = Sdk.COMPILE_MINOR
            defaultConfig {
                minSdk = Sdk.MIN
                targetSdk = Sdk.TARGET
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
                isCoreLibraryDesugaringEnabled = true
            }
            testOptions {
                unitTests.isIncludeAndroidResources = true
                unitTests.isReturnDefaultValues = true
            }
        }
        dependencies.add("coreLibraryDesugaring", libs.desugar.jdk.libs)
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
    }
    // Modules without tests yet (generated Hilt sources count as "test sources") must not fail the build.
    tasks.withType<Test>().configureEach { failOnNoDiscoveredTests.set(false) }
    // Same JVM target and strictness for every Kotlin compilation (built-in Kotlin of AGP 9 and
    // plain JVM modules alike).
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.addAll("-Xjsr305=strict")
        }
    }
}
