import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Version derived from the latest git tag "vMAJOR.MINOR.PATCH" (see docs/DECISIONS.md).
// versionCode = MAJOR * 10000 + MINOR * 100 + PATCH. Untagged builds get 0.0.1-dev.
val gitDescribe: String = providers.exec {
    commandLine("git", "describe", "--tags", "--match", "v[0-9]*", "--abbrev=0")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }.getOrElse("")
val semver = Regex("""v(\d+)\.(\d+)\.(\d+)""").matchEntire(gitDescribe)
val appVersionName = semver?.let { "${it.groupValues[1]}.${it.groupValues[2]}.${it.groupValues[3]}" } ?: "0.0.1-dev"
val appVersionCode = semver?.let {
    it.groupValues[1].toInt() * 10000 + it.groupValues[2].toInt() * 100 + it.groupValues[3].toInt()
} ?: 1

// Release signing: from environment (CI secrets) or an untracked signing.properties.
val signingProps = Properties().apply {
    val f = rootProject.file("signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: signingProps.getProperty(prop)

android {
    namespace = "one.mortendnk.files"

    defaultConfig {
        applicationId = "one.mortendnk.files"
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        val storeFilePath = signingValue("SIGNING_KEYSTORE_FILE", "storeFile")
        if (storeFilePath != null) {
            create("release") {
                storeFile = file(storeFilePath)
                storePassword = signingValue("SIGNING_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("SIGNING_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("SIGNING_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            vcsInfo.include = false
        }
        // Release-like build for :baselineprofile (profile generation and start-up benchmarks):
        // not minified, so the captured rules carry real class names (R8 rewrites them for release),
        // profileable by the shell, signed with the debug key. Never distributed.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    // Reproducible builds / F-Droid: no encrypted dependency metadata blob in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += setOf("/DebugProbesKt.bin", "/META-INF/DEPENDENCIES", "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "/META-INF/LICENSE.md", "/META-INF/LICENSE-notice.md", "/META-INF/NOTICE.md", "/META-INF/INDEX.LIST")
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:filesystem"))
    implementation(project(":core:security"))
    implementation(project(":core:database"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:viewer"))
    implementation(project(":feature:properties"))
    implementation(project(":feature:trash"))
    implementation(project(":feature:cleanup"))
    implementation(project(":feature:connections"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.profileinstaller)
    // Aligns the version profileinstaller pulls in (1.1.0) with what the test libraries need (1.2.0);
    // the app's runtime classpath pins it strictly for the instrumented test APK.
    implementation(libs.androidx.concurrent.futures)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material3.adaptive)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.compose.material.icons.extended)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
    debugImplementation(libs.compose.ui.test.manifest)
}

// --- Dependency licenses --------------------------------------------------------------------
// Reads the POM of every runtime dependency, writes a JSON report that the About screen shows
// (assets/licenses.json) and fails if a dependency has no license or one that is not compatible
// with GPL-3.0.
val allowedLicenses = listOf(
    "apache", "mit", "bsd", "isc", "gpl", "lgpl", "mpl", "eclipse public license", "epl", "cddl",
    "public domain", "unlicense", "zlib", "bouncy castle", "android software development kit license",
    "creative commons", "cc0", "the json license",
)

abstract class LicenseReportTask : DefaultTask() {
    @get:org.gradle.api.tasks.Input
    abstract val coordinates: ListProperty<String>

    @get:org.gradle.api.tasks.InputFiles
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    abstract val poms: ConfigurableFileCollection

    @get:org.gradle.api.tasks.Input
    abstract val allowed: ListProperty<String>

    /** group:artifact -> license, for POMs that inherit the license from a parent POM (verified by hand). */
    @get:org.gradle.api.tasks.Input
    abstract val overrides: MapProperty<String, String>

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDir: DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun run() {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        val entries = mutableListOf<Triple<String, String, String>>()
        val problems = mutableListOf<String>()
        val pomByName = poms.files.associateBy { it.name }
        for (coordinate in coordinates.get().sorted()) {
            val (group, name, version) = coordinate.split(":")
            val pom = pomByName["$name-$version.pom"]
            var license = ""
            var url = ""
            if (pom != null) {
                val doc = factory.newDocumentBuilder().parse(pom)
                val licenses = doc.getElementsByTagName("license")
                if (licenses.length > 0) {
                    val first = licenses.item(0) as org.w3c.dom.Element
                    license = first.getElementsByTagName("name").item(0)?.textContent?.trim().orEmpty()
                    url = first.getElementsByTagName("url").item(0)?.textContent?.trim().orEmpty()
                }
            }
            // AndroidX/Google artifacts often inherit the license from a parent POM.
            if (license.isEmpty() && (group.startsWith("androidx") || group.startsWith("com.google.android") || group.startsWith("com.android"))) {
                license = "The Apache Software License, Version 2.0"
                url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
            }
            if (license.isEmpty()) overrides.get()["$group:$name"]?.let { license = it }
            if (license.isEmpty()) {
                problems += "$coordinate: no license found"
            } else if (allowed.get().none { license.lowercase().contains(it) }) {
                problems += "$coordinate: license '$license' is not on the allow list"
            }
            entries += Triple(coordinate, license, url)
        }
        val json = entries.joinToString(",\n", "[\n", "\n]") { (c, l, u) ->
            fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
            """  {"artifact": "${esc(c)}", "license": "${esc(l)}", "url": "${esc(u)}"}"""
        }
        outputDir.get().file("licenses.json").asFile.apply { parentFile.mkdirs(); writeText(json) }
        if (problems.isNotEmpty()) throw GradleException("Dependency license check failed:\n" + problems.joinToString("\n"))
    }
}

val checkDependencyLicenses by tasks.registering(LicenseReportTask::class) {
    val runtime = configurations.named("releaseRuntimeClasspath")
    val ids = runtime.map { c ->
        c.incoming.resolutionResult.allComponents.mapNotNull { it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier }
    }
    coordinates.set(ids.map { list -> list.map { "${it.group}:${it.module}:${it.version}" } })
    poms.from(ids.map { list ->
        dependencies.createArtifactResolutionQuery()
            .forComponents(list)
            .withArtifacts(org.gradle.maven.MavenModule::class.java, org.gradle.maven.MavenPomArtifact::class.java)
            .execute().resolvedComponents
            .flatMap { it.getArtifacts(org.gradle.maven.MavenPomArtifact::class.java) }
            .mapNotNull { (it as? org.gradle.api.artifacts.result.ResolvedArtifactResult)?.file }
    })
    allowed.set(allowedLicenses)
    overrides.set(
        mapOf(
            "com.github.topjohnwu.libsu:core" to "Apache License 2.0",
            "com.github.topjohnwu.libsu:nio" to "Apache License 2.0",
            "com.github.topjohnwu.libsu:service" to "Apache License 2.0",
            "com.google.guava:listenablefuture" to "The Apache Software License, Version 2.0",
            // Declared in the guava-parent POM, which the check does not follow.
            "com.google.guava:guava" to "Apache License, Version 2.0",
            "com.google.guava:failureaccess" to "Apache License, Version 2.0",
            "commons-io:commons-io" to "Apache License, Version 2.0",
            "commons-net:commons-net" to "Apache License, Version 2.0",
            "org.apache.commons:commons-lang3" to "Apache License, Version 2.0",
            "org.slf4j:slf4j-api" to "MIT License",
        ),
    )
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(checkDependencyLicenses, LicenseReportTask::outputDir)
        // The shared sample files, for the viewer tests on a device (ViewerFixturesTest).
        variant.androidTest?.sources?.assets?.addStaticSourceDirectory(rootProject.file("core/testing/fixtures").path)
    }
}
