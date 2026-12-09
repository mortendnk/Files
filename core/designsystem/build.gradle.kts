plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "one.mortendnk.files.core.designsystem"
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.material3)
    api(libs.compose.material.icons.extended)
    api(libs.compose.ui.tooling.preview)
    debugApi(libs.compose.ui.tooling)
    implementation(libs.androidx.core.ktx)
    api(project(":core:filesystem"))
    api(libs.coil.compose)
    testImplementation(libs.junit)
}
