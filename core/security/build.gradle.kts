plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "one.mortendnk.files.core.security"
}

dependencies {
    implementation(project(":core:common"))
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}
