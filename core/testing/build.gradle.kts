plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "one.mortendnk.files.core.testing"
}

dependencies {
    api(project(":core:filesystem"))
    api(libs.junit)
    api(libs.truth)
    api(libs.kotlinx.coroutines.test)
}
