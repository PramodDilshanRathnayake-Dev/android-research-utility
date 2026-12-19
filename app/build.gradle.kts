plugins {
    id("com.android.application")
}

// ---- configuration: config/ax-research.env (+ optional config/ax-research.local.env) -> BuildConfig ----------------
val envDefaults = linkedMapOf(
    "AX_SERVICE_ID" to null, "AX_RETENTION_DAYS" to null, "AX_SESSION_TTL_MS" to null, // required
    "AX_TARGET_PACKAGES" to "", "AX_EXCLUDE_PACKAGES" to "", "AX_SECTION_IDLE_MS" to "30000",
    "AX_QUEUE_CAPACITY" to "512", "AX_STATS_INTERVAL_MS" to "300000", "AX_HEARTBEAT_INTERVAL_MS" to "60000",
    "AX_DEBUG_LEVEL" to "DEBUG", "AX_REPORT_DIR" to "reports", "AX_LOG_DIR" to "logs", "AX_META_DIR" to "metadata",
    "AX_MAX_TEXT_CODE_POINTS" to "20000", "AX_SENSITIVE_FILTER" to "ON",
)

fun readEnv(f: File): Map<String, String> {
    if (!f.exists()) return emptyMap()
    val out = linkedMapOf<String, String>()
    f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
        val i = line.indexOf('=')
        require(i > 0) { "${f.name}: bad line '$line' (expected KEY=value)" }
        out[line.substring(0, i).trim()] = line.substring(i + 1).trim()
    }
    return out
}

val mainEnv = readEnv(rootProject.file("config/ax-research.env"))
val localEnv = readEnv(rootProject.file("config/ax-research.local.env"))
val unknownKeys = (mainEnv.keys + localEnv.keys) - envDefaults.keys
require(unknownKeys.isEmpty()) { "Unknown configuration key(s): $unknownKeys" }
val env: Map<String, String> = envDefaults.keys.associateWith { k ->
    localEnv[k] ?: mainEnv[k] ?: envDefaults[k] ?: error("Required configuration key $k is missing from config/ax-research.env")
}
fun envLong(k: String, min: Long): Long {
    val v = env.getValue(k).toLongOrNull() ?: error("$k must be an integer, got '${env[k]}'")
    require(v >= min) { "$k must be >= $min, got $v" }
    return v
}
envLong("AX_RETENTION_DAYS", 1); envLong("AX_SESSION_TTL_MS", 0); envLong("AX_SECTION_IDLE_MS", 1000)
envLong("AX_QUEUE_CAPACITY", 16); envLong("AX_STATS_INTERVAL_MS", 10000); envLong("AX_HEARTBEAT_INTERVAL_MS", 5000)
envLong("AX_MAX_TEXT_CODE_POINTS", 100)
require(env.getValue("AX_SENSITIVE_FILTER") in setOf("ON", "OFF")) { "AX_SENSITIVE_FILTER must be ON or OFF" }
require(env.getValue("AX_DEBUG_LEVEL") in setOf("ERROR", "WARN", "INFO", "DEBUG")) { "AX_DEBUG_LEVEL must be ERROR|WARN|INFO|DEBUG" }
require(Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+").matches(env.getValue("AX_SERVICE_ID"))) { "AX_SERVICE_ID must be a valid application id" }
listOf("AX_REPORT_DIR", "AX_LOG_DIR", "AX_META_DIR").forEach { require(Regex("[A-Za-z0-9._-]+").matches(env.getValue(it))) { "$it must be a simple folder name" } }

android {
    namespace = "dev.axresearch.app"
    compileSdk = 34

    defaultConfig {
        applicationId = env.getValue("AX_SERVICE_ID")
        minSdk = 27
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
        resValue("string", "service_label", env.getValue("AX_SERVICE_ID"))
        fun str(k: String) = buildConfigField("String", k, "\"" + env.getValue(k).replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
        fun lng(k: String) = buildConfigField("long", k, env.getValue(k) + "L")
        fun int(k: String) = buildConfigField("int", k, env.getValue(k))
        str("AX_SERVICE_ID"); lng("AX_RETENTION_DAYS"); lng("AX_SESSION_TTL_MS"); str("AX_TARGET_PACKAGES"); str("AX_EXCLUDE_PACKAGES")
        lng("AX_SECTION_IDLE_MS"); int("AX_QUEUE_CAPACITY"); lng("AX_STATS_INTERVAL_MS"); lng("AX_HEARTBEAT_INTERVAL_MS")
        str("AX_DEBUG_LEVEL"); str("AX_REPORT_DIR"); str("AX_LOG_DIR"); str("AX_META_DIR"); int("AX_MAX_TEXT_CODE_POINTS")
        buildConfigField("boolean", "AX_SENSITIVE_FILTER_ON", (env.getValue("AX_SENSITIVE_FILTER") == "ON").toString())
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }

    buildTypes {
        debug {
            isDebuggable = true
        }
        release {
            isMinifyEnabled = false
            isDebuggable = false
            // Sideloaded private APK: signed with the local debug keystore so it installs without a release key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
}
