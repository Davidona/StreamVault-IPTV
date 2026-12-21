plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
    alias(libs.plugins.kover)
}

android {
    namespace = "com.streamvault.data"
    compileSdk = 36

    defaultConfig {
        minSdk = 25
        buildConfigField("boolean", "STALKER_ADAPTIVE_INDEXING", "true")
        val requestedStalkerPageConcurrency = providers.gradleProperty("stalkerIndexPageConcurrency")
            .orNull
            ?.toIntOrNull()
            ?.coerceIn(1, 8)
            ?: 8
        buildConfigField("int", "STALKER_INDEX_PAGE_CONCURRENCY", requestedStalkerPageConcurrency.toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // Library instrumentation runs as its own APK on current Android.
        targetSdk = 36
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        baseline = file("lint-baseline.xml")
        warningsAsErrors = true
    }

    room {
        schemaDirectory("$projectDir/schemas")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

kover {
    currentProject {
        createVariant("ci") {
            add("debug")
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(project(":domain"))
    implementation(project(":core:navigation"))

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // WorkManager
    implementation(libs.work.runtime.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    // Networking
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.gson)
    implementation(libs.kotlinx.serialization.json)

    // Google Sign-In (Drive sync)
    implementation(libs.play.services.auth)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Coroutines
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    // DataStore
    implementation(libs.datastore.preferences)
    implementation(libs.security.crypto)

    // Core
    implementation(libs.core.ktx)
    implementation(libs.documentfile)
    implementation(libs.tracing)
    implementation(libs.jcifs.ng)
    implementation(libs.xz)

    // Unit tests
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
    // kxml2: JVM XmlPullParser implementation needed for XmltvParser unit tests
    // (Android platform provides its own impl; the JVM test runner needs an explicit one)
    testImplementation(libs.kxml2)
    // Mocking for SyncManagerTest
    testImplementation(libs.mockito.kotlin)

    // Android instrumentation tests
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.work.testing)
}

afterEvaluate {
    val debugUnitTests = tasks.named<org.gradle.api.tasks.testing.Test>("testDebugUnitTest")
    // The data suite runs ~3,000 tests (many Robolectric/Room) in one JVM, and the Trakt
    // 100k-play import test needs headroom on top; Gradle's 512 MB default ran out after 1.2.9
    // stage 10a added Room DAO and migration tests. TV-class heap limits are covered by
    // lowHeapBackupAdmissionTest below, not by this task.
    debugUnitTests.configure { maxHeapSize = "1g" }
    tasks.register<org.gradle.api.tasks.testing.Test>("lowHeapBackupAdmissionTest") {
        group = "verification"
        description = "Runs backup admission tests with a TV-class constrained heap."
        dependsOn(
            "transformDebugUnitTestClassesWithAsm",
            "processDebugUnitTestJavaRes"
        )
        testClassesDirs = debugUnitTests.get().testClassesDirs
        classpath = debugUnitTests.get().classpath
        maxHeapSize = "128m"
        filter {
            includeTestsMatching("com.streamvault.data.manager.BackupManagerImplTest")
        }
    }
}
