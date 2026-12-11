plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "one.mortendnk.files.core.filesystem"
    testOptions {
        unitTests.all {
            // Contract tests against the Docker test servers only run when the environment says
            // the servers are up (see tools/test-env and docs/TESTING.md).
            it.environment.putAll(System.getenv().filterKeys { k -> k.startsWith("FILES_TEST_") })
            it.maxHeapSize = "2g"
            it.testLogging {
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                events("failed")
                // The disruption tests narrate each step, so a CI log shows where they stand.
                showStandardStreams = System.getenv("FILES_TEST_DISRUPT") == "1"
            }
        }
    }
}

dependencies {
    api(project(":core:common"))
    implementation(project(":core:security"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.exifinterface)

    implementation(libs.smbj) {
        exclude(group = "org.bouncycastle")
    }
    implementation(libs.sshj) {
        exclude(group = "org.bouncycastle")
    }
    // Share enumeration (SRVSVC NetShareEnum), as in Material Files. Its JRE Guava is swapped for the
    // Android flavour and it must not pull a different smbj or BouncyCastle.
    implementation(libs.smbj.rpc) {
        exclude(group = "com.google.guava", module = "guava")
        exclude(group = "com.hierynomus", module = "smbj")
        exclude(group = "org.bouncycastle")
    }
    implementation(libs.guava.android)
    // smbj-rpc asks for commons-lang3 3.4 (2015, CVE-2025-48924); require a current release.
    implementation(libs.commons.lang3)
    implementation(libs.bouncycastle.prov)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.commons.net)
    implementation(libs.okhttp)
    implementation(libs.libsu.core)
    implementation(libs.libsu.nio)
    implementation(libs.libarchive)

    testImplementation(project(":core:testing"))
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.sshd.sftp)
    testImplementation(libs.ftpserver.core)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.slf4j.nop)
    androidTestImplementation(project(":core:testing"))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
