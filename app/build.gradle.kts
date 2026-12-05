import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.sakhisafe.krmvqp"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "AI_PROXY_URL", "\"\"")
    buildConfigField("String", "WHATSAPP_BRIDGE_URL", "\"\"")

    // When google-services.json is absent or lacks a Web OAuth client (client_type: 3) in CI,
    // define a fallback default_web_client_id resource so R.string.default_web_client_id always compiles.
    val googleServicesFile = file("google-services.json")
    val hasGoogleServicesWebClient = runCatching {
      googleServicesFile.exists() &&
        Regex("\"client_type\"\\s*:\\s*3").containsMatchIn(googleServicesFile.readText())
    }.getOrDefault(false)
    if (!hasGoogleServicesWebClient) {
      val fallbackWebClientId = System.getenv("GOOGLE_WEB_CLIENT_ID")?.trim().orEmpty()
      resValue("string", "default_web_client_id", fallbackWebClientId)
    }
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
    resValues = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  val envFile = rootProject.file(".env")
  val envExampleFile = rootProject.file(".env.example")
  propertiesFileName = if (envFile.exists()) ".env" else ".env.example"
  defaultPropertiesFileName = ".env.example"
  ignoreList.addAll(
    listOf(
      "BRIDGE_API_RATE_LIMIT_PER_MIN",
      "FIREBASE_APPCHECK_DEBUG_TOKEN",
      "FIREBASE_PROJECT_ID",
      "FIREBASE_SERVICE_ACCOUNT_JSON",
      "FIREBASE_SERVICE_ACCOUNT_PATH",
      "FIRESTORE_DATABASE_ID",
      "HOST",
      "JC_MERCHANT_ID",
      "JC_PASSWORD",
      "JC_SALT",
      "JC_URL",
      "META_ACCESS_TOKEN",
      "META_APP_SECRET",
      "META_PHONE_NUMBER_ID",
      "META_VERIFY_TOKEN",
      "OPENROUTER_API_KEY",
      "OPENROUTER_TEXT_MODELS",
      "OPENROUTER_VISION_MODELS",
      "PAY_RATE_LIMIT_PER_MIN",
      "PAYMENT_PROVIDER",
      "PORT",
      "PUBLIC_URL",
      "SAFEPAY_ENV",
      "SAFEPAY_DEMO_ENABLED",
      "SAFEPAY_PUBLIC_KEY",
      "SAFEPAY_SECRET",
      "SAFEPAY_WEBHOOK_SECRET",
      "GEMINI_API_KEY",
      "GOOGLE_AI_API_KEY",
      "GEMINI_TEXT_MODELS",
      "GEMINI_VISION_MODELS",
      "GROQ_API_KEY",
      "GROQ_TEXT_MODELS",
      "GROQ_VISION_MODELS",
      "CEREBRAS_API_KEY",
      "CEREBRAS_TEXT_MODELS",
      "MISTRAL_API_KEY",
      "MISTRAL_TEXT_MODELS",
      "MISTRAL_VISION_MODELS",
      "AI_CUSTOM_BASE_URL",
      "AI_CUSTOM_API_KEY",
      "AI_CUSTOM_MODEL",
      "AI_CUSTOM_TEXT_MODELS",
      "AI_CUSTOM_VISION_MODELS",
      "AI_PROVIDER_ORDER",
      "SESSION_ENCRYPTION_KEY",
      "BRIDGE_CRON_SECRET",
      "FCM_PROBE_ENABLED",
      "WA_CUSTOMER_HOURLY_CAP",
      "WA_CUSTOMER_MEMORY_TTL_MS",
      "WA_DAILY_CAP",
      "WA_PROFILE_REFRESH_MS",
      "WA_REPLIES_PER_MIN",
      "WA_REPLY_DELAY_MAX_MS",
      "WA_REPLY_DELAY_MIN_MS",
      "WA_SESSION_TTL_DAYS",
      "WA_SESSION_TTL_MS"
    )
  )
  fun effectiveEnvValue(key: String): String? {
    val envLine = if (envFile.exists()) {
      envFile.readLines().lastOrNull { it.substringBefore("=").trim() == key && it.contains("=") }
    } else null
    if (envLine != null) {
      return envLine.substringAfter("=").trim().trim('"')
    }
    val exampleLine = if (envExampleFile.exists()) {
      envExampleFile.readLines().lastOrNull { it.substringBefore("=").trim() == key && it.contains("=") }
    } else null
    return exampleLine?.substringAfter("=")?.trim()?.trim('"')
  }
  fun hasNonBlankKey(key: String): Boolean = !effectiveEnvValue(key).isNullOrEmpty()
  listOf(envExampleFile, envFile)
    .filter { it.exists() }
    .flatMap { it.readLines() }
    .mapNotNull { line ->
      val trimmed = line.trim()
      if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) null
      else trimmed.substringBefore("=").trim()
    }
    .distinct()
    .forEach { key ->
      if (!hasNonBlankKey(key) && key != "AI_PROXY_URL" && key != "WHATSAPP_BRIDGE_URL") {
        ignoreList.add(key)
      }
    }
  if (!hasNonBlankKey("AI_PROXY_URL")) {
    ignoreList.add("AI_PROXY_URL")
  }
  if (!hasNonBlankKey("WHATSAPP_BRIDGE_URL")) {
    ignoreList.add("WHATSAPP_BRIDGE_URL")
  }
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.zxing.core)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.play.services.auth)
  implementation(libs.play.services.base)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
