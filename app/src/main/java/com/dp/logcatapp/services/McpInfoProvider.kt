package com.dp.logcatapp.services

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Supplies the device/app facts that MCP tools report, and resolves package names to UIDs so
 * logs can be filtered by application.
 *
 * Kept behind an interface so [McpLogServer] stays usable (and unit testable) on a plain JVM.
 */
interface McpInfoProvider {

  /** Device and app identity, with only non-null string values. */
  fun deviceInfo(): Map<String, String>

  /** Installed packages matching [query], as (package name, uid) pairs. */
  fun installedPackages(query: String, limit: Int): List<Pair<String, Int>>

  /** UID owning [packageName], or null when the package is not installed. */
  fun packageUid(packageName: String): Int?

  /** A provider that knows nothing; used by tests and when no Context is available. */
  object None : McpInfoProvider {
    override fun deviceInfo(): Map<String, String> = emptyMap()

    override fun installedPackages(query: String, limit: Int): List<Pair<String, Int>> = emptyList()

    override fun packageUid(packageName: String): Int? = null
  }
}

/** Reads device identity and installed packages from the Android [PackageManager]. */
class AndroidMcpInfoProvider(context: Context) : McpInfoProvider {
  private val appContext = context.applicationContext
  private val packageManager = appContext.packageManager

  override fun deviceInfo(): Map<String, String> {
    val info = linkedMapOf<String, String>()
    info["manufacturer"] = Build.MANUFACTURER.orEmpty()
    info["brand"] = Build.BRAND.orEmpty()
    info["model"] = Build.MODEL.orEmpty()
    info["device"] = Build.DEVICE.orEmpty()
    info["product"] = Build.PRODUCT.orEmpty()
    info["androidVersion"] = Build.VERSION.RELEASE.orEmpty()
    info["sdkInt"] = Build.VERSION.SDK_INT.toString()
    info["abis"] = Build.SUPPORTED_ABIS.joinToString(",")
    info["appPackage"] = appContext.packageName
    @Suppress("DEPRECATION")
    val packageInfo = try {
      packageManager.getPackageInfo(appContext.packageName, 0)
    } catch (e: PackageManager.NameNotFoundException) {
      null
    }
    if (packageInfo != null) {
      info["appVersionName"] = packageInfo.versionName.orEmpty()
      @Suppress("DEPRECATION")
      val versionCode = if (Build.VERSION.SDK_INT >= 28) {
        packageInfo.longVersionCode
      } else {
        packageInfo.versionCode.toLong()
      }
      info["appVersionCode"] = versionCode.toString()
    }
    return info
  }

  override fun installedPackages(query: String, limit: Int): List<Pair<String, Int>> {
    @Suppress("DEPRECATION")
    val packages = try {
      packageManager.getInstalledPackages(0)
    } catch (e: Exception) {
      emptyList()
    }
    val needle = query.trim()
    return packages.asSequence()
      .mapNotNull { info ->
        val appInfo = info.applicationInfo ?: return@mapNotNull null
        val name = info.packageName ?: return@mapNotNull null
        if (needle.isNotEmpty() && !name.contains(needle, ignoreCase = true)) {
          return@mapNotNull null
        }
        name to appInfo.uid
      }
      .distinctBy { it.first }
      .sortedBy { it.first }
      .take(limit.coerceIn(1, 500))
      .toList()
  }

  override fun packageUid(packageName: String): Int? {
    if (packageName.isBlank()) return null
    return try {
      @Suppress("DEPRECATION")
      packageManager.getApplicationInfo(packageName, 0).uid
    } catch (e: PackageManager.NameNotFoundException) {
      null
    }
  }
}
