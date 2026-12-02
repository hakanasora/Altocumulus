package altocumulus.battery.stats.bridge

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import altocumulus.battery.stats.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

internal data class CachedAppMeta(
    val displayName: String,
    val iconPath: String?
)

internal class PackageIconCache(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val iconDir = File(appContext.cacheDir, "package_icons")
    private val memMeta = ConcurrentHashMap<String, CachedAppMeta>()
    private val packageLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun resolveAppMeta(packageName: String): CachedAppMeta {
        memMeta[packageName]?.let { cached ->
            if (cached.iconPath == null || File(cached.iconPath).exists()) {
                return cached
            }
        }
        val meta = withContext(Dispatchers.IO) {
            val appInfo = try {
                packageManager.getApplicationInfo(packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            val displayName = when {
                packageName == "other" -> "其他"
                appInfo == null -> packageName
                else -> packageManager.getApplicationLabel(appInfo).toString()
            }
            val iconPath = resolveIconFilePath(packageName, appInfo != null)
            CachedAppMeta(displayName = displayName, iconPath = iconPath)
        }
        memMeta[packageName] = meta
        return meta
    }

    suspend fun resolveIconPath(packageName: String): String =
        resolveAppMeta(packageName).iconPath ?: resolveDefaultIconPath()

    @Suppress("DEPRECATION")
    private suspend fun resolveIconFilePath(packageName: String, isInstalled: Boolean): String {
        val mutex = packageLocks.computeIfAbsent(packageName) { Mutex() }
        return mutex.withLock {
            iconDir.mkdirs()
            if (!isInstalled) {
                return@withLock resolveDefaultIconPath()
            }
            try {
                val packageInfo = packageManager.getPackageInfo(packageName, 0)
                val updateTag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    packageInfo.versionCode.toLong()
                }
                val stamp = "${packageInfo.lastUpdateTime}_$updateTag"
                val pkgDir = File(iconDir, packageName)
                val target = File(pkgDir, "$stamp.webp")
                if (target.exists()) {
                    return@withLock target.absolutePath
                }
                pkgDir.deleteRecursively()
                pkgDir.mkdirs()
                val drawable = try {
                    packageManager.getApplicationIcon(packageName)
                } catch (_: Resources.NotFoundException) {
                    null
                } ?: return@withLock resolveDefaultIconPath()
                saveDrawableWebp(drawable, target)
                target.absolutePath
            } catch (_: Exception) {
                resolveDefaultIconPath()
            }
        }
    }

    private suspend fun resolveDefaultIconPath(): String {
        iconDir.mkdirs()
        val fallback = File(iconDir, "default_icon.webp")
        if (fallback.exists()) {
            return fallback.absolutePath
        }
        val drawable = ResourcesCompat.getDrawable(
            appContext.resources,
            R.mipmap.default_app_icon,
            appContext.theme
        ) ?: return ""
        saveDrawableWebp(drawable, fallback)
        return fallback.absolutePath
    }

    private suspend fun saveDrawableWebp(drawable: Drawable, target: File) {
        val bitmap = withContext(Dispatchers.Default) {
            drawable.toBitmap(width = 128, height = 128)
        }
        val partial = File.createTempFile(target.name, ".tmp", target.parentFile)
        try {
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            val written = FileOutputStream(partial).use { fos ->
                bitmap.compress(format, 90, fos)
            }
            if (!written || !partial.renameTo(target)) {
                if (!target.exists()) {
                    throw IOException("Failed saving icon ${target.name}")
                }
            }
        } finally {
            partial.delete()
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}
