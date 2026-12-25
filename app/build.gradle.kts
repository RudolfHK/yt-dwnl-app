import java.time.LocalDate
import java.time.ZoneOffset
import com.android.build.api.dsl.ApplicationExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application) // AGP 9: Kotlin support is built in
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

configure<ApplicationExtension> {
    namespace = "io.github.rudolfhk.audiosaver"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.rudolfhk.audiosaver"
        // 29 (Android 10): first release with MediaStore RELATIVE_PATH/IS_PENDING, so saving to
        // Music/ needs no storage permission on every supported version.
        minSdk {
            version = release(29)
        }
        targetSdk {
            version = release(37)
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The release workflow sets the name from the tag (v1.2.3 -> "1.2.3"), and the code follows
        // from it (1.2.3 -> 1002003), so every release installs over the one before. CI test builds
        // set the code to their run number. The update check compares versionName with GitHub.
        val releaseName = providers.environmentVariable("AUDIOSAVER_VERSION_NAME").orNull
        versionCode = providers.environmentVariable("AUDIOSAVER_VERSION_CODE").orNull?.toInt()
            ?: releaseName?.let(::versionCodeOf)
            ?: 1
        versionName = releaseName ?: "1.0"

        // Shown in the About dialog. The date is the build day (UTC) unless CI pins it.
        val buildDate = providers.environmentVariable("AUDIOSAVER_BUILD_DATE").orNull
            ?: LocalDate.now(ZoneOffset.UTC).toString()
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")
        val versions = libs.versions
        mapOf(
            "OKHTTP" to versions.okhttp, "KOTLIN" to versions.kotlin, "COROUTINES" to versions.coroutines,
            "SERIALIZATION" to versions.serialization, "COMPOSE" to versions.compose, "MATERIAL3" to versions.material3,
            "JUMP3R" to versions.jump3r, "ANDROIDX_CORE" to versions.core, "ACTIVITY" to versions.activity,
            "LIFECYCLE" to versions.lifecycle, "DESUGAR" to versions.desugar,
        ).forEach { (name, version) -> buildConfigField("String", "V_$name", "\"${version.get()}\"") }
    }

    // Release signing only when a keystore is provided (CI secrets); otherwise the debug key.
    val keystore = providers.environmentVariable("AUDIOSAVER_KEYSTORE").orNull
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = providers.environmentVariable("AUDIOSAVER_KEYSTORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("AUDIOSAVER_KEY_ALIAS").orNull
            keyPassword = providers.environmentVariable("AUDIOSAVER_KEY_PASSWORD").orNull
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // No release keystore in the repo: without the CI secrets, sign with the debug key so
            // `assembleRelease` still yields an installable APK for personal use.
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }

    compileOptions {
        // NewPipeExtractor uses java.nio APIs that only exist natively from API 33.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // The README screenshots are drawn by a test on the PC, which needs the app's resources.
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/README.md", "META-INF/CHANGES", "META-INF/COPYRIGHT")
        }
        jniLibs {
            // Compose's only native library comes already stripped from AndroidX. Without an NDK,
            // AGP can't try again and warns "Unable to strip" on every build. The APK is the same.
            keepDebugSymbols += "**/libandroidx.graphics.path.so"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":engine-newpipe"))

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)
    // Compose brings it too; named here because the app's own baseline profile depends on it.
    implementation(libs.androidx.profileinstaller)
    debugImplementation(libs.androidx.compose.ui.tooling)

    coreLibraryDesugaring(libs.android.desugar)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}

// The app's only unit test draws the screenshots for the README, so it runs only on request:
// ./gradlew :app:testDebugUnitTest -Pscreenshots
tasks.withType<Test>().configureEach {
    val requested = providers.gradleProperty("screenshots").isPresent
    onlyIf("only with -Pscreenshots") { requested }
    systemProperty("screenshots.dir", rootDir.resolve("docs/images").path)
    maxHeapSize = "1g"
}

/** "1.2.3" -> 1_002_003 ("1.2" counts as "1.2.0"). Each part stays below 1000, so the code fits an Int. */
fun versionCodeOf(name: String): Int {
    val match = requireNotNull(Regex("""(\d{1,3})\.(\d{1,3})(?:\.(\d{1,3}))?""").matchEntire(name)) {
        "Release versions look like 1.2 or 1.2.3, not \"$name\""
    }
    val (major, minor, patch) = match.destructured
    return major.toInt() * 1_000_000 + minor.toInt() * 1_000 + (patch.ifEmpty { "0" }).toInt()
}
