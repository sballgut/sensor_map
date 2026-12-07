plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val aeSources by tasks.registering(Sync::class) {
    from(rootProject.file("../android/app/src/main/java"))
    exclude("com/example/sensorae/SensorIdentity.java", "com/example/sensorae/ui/d1/**")
    into(layout.buildDirectory.dir("generated/sources/ae/main"))
}
val aeTests by tasks.registering(Sync::class) {
    from(rootProject.file("../android/app/src/test/java"))
    exclude("com/example/sensorae/ui/d1/**")
    into(layout.buildDirectory.dir("generated/sources/ae/test"))
}
android {
    sourceSets["test"].java.srcDir(layout.buildDirectory.dir("generated/sources/ae/test").get().asFile)
    sourceSets["main"].java.srcDir(layout.buildDirectory.dir("generated/sources/ae/main").get().asFile)
    namespace = "kr.ac.campusroute"
    compileSdk = 37
    defaultConfig {
        applicationId = "kr.ac.campusroute"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
tasks.named("preBuild") { dependsOn(aeSources, aeTests) }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.code.gson:gson:2.11.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
