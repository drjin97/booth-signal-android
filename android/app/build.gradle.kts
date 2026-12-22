plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("com.google.devtools.ksp") }
val boothBackendBaseUrl = providers.gradleProperty("boothBackendBaseUrl").orElse("https://wasans.cloud/").get()
val boothSourcePageId = providers.gradleProperty("boothSourcePageId").orElse("").get()
android {
    namespace = "com.drjin.boothsignal"; compileSdk = 35
    defaultConfig {
        applicationId = "com.drjin.boothsignal"; minSdk = 26; targetSdk = 35
        versionCode = 10; versionName = "1.1.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "BACKEND_BASE_URL", "\"$boothBackendBaseUrl\"")
        buildConfigField("String", "SOURCE_PAGE_ID", "\"$boothSourcePageId\"")
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.8" }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.12.0"); implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0"); implementation("androidx.activity:activity-compose:1.8.2")
    val bom = platform("androidx.compose:compose-bom:2024.02.00"); implementation(bom); implementation("androidx.compose.ui:ui"); implementation("androidx.compose.ui:ui-tooling-preview"); implementation("androidx.compose.material3:material3"); implementation("androidx.compose.material:material-icons-extended"); debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.room:room-ktx:2.6.1"); ksp("androidx.room:room-compiler:2.6.1"); implementation("androidx.work:work-runtime-ktx:2.9.0"); implementation("androidx.security:security-crypto:1.1.0-alpha06"); implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3"); implementation("com.squareup.okhttp3:okhttp:4.12.0"); implementation("io.coil-kt:coil-compose:2.6.0")
    testImplementation("junit:junit:4.13.2"); androidTestImplementation("androidx.test.ext:junit:1.1.5"); androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1"); androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0"); androidTestImplementation(bom); androidTestImplementation("androidx.compose.ui:ui-test-junit4"); debugImplementation("androidx.compose.ui:ui-test-manifest")
}
