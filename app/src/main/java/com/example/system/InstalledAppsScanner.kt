package com.example.system

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.example.data.model.InstalledAppInfo
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class InstalledAppsScanner(private val context: Context) {

    private val iconCache = ConcurrentHashMap<String, ImageBitmap>()

    private val systemEssentialPackages = setOf(
        "com.android.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.android.vending",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.contacts",
        "com.google.android.contacts",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.android.gallery3d",
        "com.google.android.apps.photos",
        "com.android.camera2",
        "com.google.android.GoogleCamera",
        "com.android.providers.downloads.ui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller"
    )

    private val alwaysExcludedPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.shell",
        "com.android.keychain"
    )

    suspend fun scanInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val excluded = buildExcludedSet(pm)
        val launcherPackages = queryLauncherPackages(pm)
        val installedApps = pm.getInstalledApplications(PackageManager.GET_META_DATA)

        installedApps.mapNotNull { appInfo ->
            val pkg = appInfo.packageName
            if (pkg in excluded) return@mapNotNull null
            if (!appInfo.enabled) return@mapNotNull null

            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val hasLauncher = pkg in launcherPackages
            val isEssential = isSystemEssentialPackage(pkg)

            // Keep all user apps with a launcher entry, all launcher system apps,
            // and interactive system essentials while hiding headless RRO/overlay stubs.
            if (isSystem && !hasLauncher && !isEssential) {
                if (!isInteractiveSystemUtility(pm, pkg)) return@mapNotNull null
            }
            if (!isSystem && !hasLauncher) return@mapNotNull null

            val label = runCatching {
                pm.getApplicationLabel(appInfo).toString().trim()
            }.getOrDefault(pkg).ifBlank { pkg }

            InstalledAppInfo(
                packageName = pkg,
                label = label,
                isSystemApp = isSystem,
                isSystemEssential = isEssential,
                hasLauncherEntry = hasLauncher
            )
        }.sortedWith(
            compareByDescending<InstalledAppInfo> { it.isSystemEssential }
                .thenBy { it.label.lowercase() }
        )
    }

    suspend fun loadAppIcon(packageName: String): ImageBitmap? {
        iconCache[packageName]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                val bitmap = drawable.toBitmap(width = 64, height = 64).asImageBitmap()
                iconCache[packageName] = bitmap
                bitmap
            }.getOrNull()
        }
    }

    fun getAppLabelSync(packageName: String): String {
        return runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString().ifBlank { packageName }
        }.getOrDefault(packageName)
    }

    /**
     * Collects all user-facing display labels for a package (both ApplicationInfo label and
     * launcher activity labels) because OEM Recents switchers such as Samsung One UI often
     * display the launcher activity label (e.g. "Phone", "My Files", "Gallery") on task cards.
     */
    fun getAllLabelsForPackageSync(packageName: String): Set<String> {
        val pm = context.packageManager
        val labels = LinkedHashSet<String>()

        runCatching {
            val info = pm.getApplicationInfo(packageName, 0)
            val appLabel = pm.getApplicationLabel(info).toString().trim()
            if (appLabel.length >= 2 && appLabel != packageName) {
                labels.add(appLabel.lowercase())
            }
        }

        runCatching {
            val launcherIntent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(packageName)
            pm.queryIntentActivities(launcherIntent, 0).forEach { resolveInfo ->
                val activityLabel = resolveInfo.loadLabel(pm).toString().trim()
                if (activityLabel.length >= 2 && activityLabel != packageName) {
                    labels.add(activityLabel.lowercase())
                }
            }
        }

        return labels
    }

    fun isSystemPackageSync(packageName: String): Boolean {
        return runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }.getOrDefault(false)
    }

    private fun isSystemEssentialPackage(pkg: String): Boolean {
        if (pkg in systemEssentialPackages) return true
        val lower = pkg.lowercase()
        return lower.endsWith(".settings") ||
            lower.contains("packageinstaller") ||
            lower.contains("documentsui")
    }

    private fun isInteractiveSystemUtility(pm: PackageManager, pkg: String): Boolean {
        val lower = pkg.lowercase()
        if (lower.contains("overlay") || lower.contains(".rro") || lower.contains("theme.")) {
            return false
        }
        val interestingKeywords = listOf(
            "settings", "installer", "files", "documents", "downloads",
            "gallery", "photos", "camera", "contacts", "dialer", "telecom",
            "messaging", "mms", "calendar", "clock", "deskclock", "calculator",
            "browser", "chrome", "vending", "permissioncontroller", "security"
        )
        if (interestingKeywords.none { lower.contains(it) }) return false
        return runCatching {
            val pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            !pkgInfo.activities.isNullOrEmpty()
        }.getOrDefault(false)
    }

    private fun queryLauncherPackages(pm: PackageManager): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching {
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())
    }

    private fun buildExcludedSet(pm: PackageManager): Set<String> {
        val set = mutableSetOf<String>()
        set.add(context.packageName)
        set.addAll(alwaysExcludedPackages)

        // Exclude default Home launcher so user cannot lock themselves out of home screen
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.let { set.add(it) }
        }

        // Exclude enabled input methods (keyboards)
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.forEach { set.add(it.packageName) }
        }

        return set
    }
}
