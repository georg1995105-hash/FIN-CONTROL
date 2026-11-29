package pro.veor.phantomcontrol

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

private val hashPattern = Regex("[0-9a-f]{64}")
internal const val APK_TYPE = "application/vnd.android.package-archive"
private const val MAX_APK_BYTES = 96L * 1024 * 1024

internal data class AppUpdate(val versionCode: Long, val versionName: String, val bytes: Long,
    val apkHash: String, val certificateHash: String)

internal fun JSONObject.readUpdate(): AppUpdate {
    require(getString("packageName") == "pro.veor.phantomcontrol" && getString("channel") == "candidate")
    return AppUpdate(getLong("versionCode"), getString("versionName"), getLong("bytes"),
        getString("apkSha256"), getString("certificateSha256")).also {
        require(it.versionCode in 1L..2147483647L && it.versionName.matches(Regex("[0-9A-Za-z.-]{1,40}")))
        require(it.bytes in 1L..MAX_APK_BYTES && hashPattern.matches(it.apkHash) && hashPattern.matches(it.certificateHash))
    }
}

internal fun ByteArray.asHex() = joinToString("") { "%02x".format(it) }

private fun PackageInfo.certificateHash(): String? = signingInfo?.apkContentsSigners?.singleOrNull()?.let {
    MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).asHex()
}

@Suppress("DEPRECATION")
internal fun installedPackage(context: Context): PackageInfo =
    context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

internal fun validateUpdate(context: Context, update: AppUpdate): Boolean {
    val installed = installedPackage(context)
    require(installed.certificateHash() == update.certificateHash) { "Подпись канала обновлений не совпадает." }
    return update.versionCode > installed.longVersionCode
}

@Suppress("DEPRECATION")
internal fun verifyUpdateArchive(context: Context, update: AppUpdate, apk: File) {
    require(validateUpdate(context, update)) { "Нужна более новая версия." }
    val info = checkNotNull(context.packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES))
    require(info.packageName == context.packageName && info.longVersionCode == update.versionCode &&
        info.versionName == update.versionName)
    require(info.certificateHash() == update.certificateHash)
    require(checkNotNull(info.applicationInfo).flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0)
}

/** Resume a downloaded candidate after Android's unknown-sources permission screen.
 * Do not depend on the network/session: the downloaded bytes, installed signer and
 * increasing version are checked again before invoking the platform installer.
 */
internal fun verifiedStagedUpdate(context: Context, name: String): File {
    require(name.endsWith(".apk") && hashPattern.matches(name.removeSuffix(".apk"))) {
        "Неверное имя файла обновления."
    }
    val apk = File(File(context.cacheDir, "updates"), name)
    require(apk.isFile && apk.length() in 1L..MAX_APK_BYTES) { "Файл обновления недоступен." }
    val digest = MessageDigest.getInstance("SHA-256")
    apk.inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    val expectedHash = name.removeSuffix(".apk")
    require(digest.digest().asHex() == expectedHash) { "Проверка целостности обновления не пройдена." }
    @Suppress("DEPRECATION")
    val info = checkNotNull(context.packageManager.getPackageArchiveInfo(
        apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)) { "APK не распознан." }
    val update = AppUpdate(info.longVersionCode, checkNotNull(info.versionName), apk.length(),
        expectedHash, checkNotNull(info.certificateHash()) { "Нет подписи APK." })
    verifyUpdateArchive(context, update, apk)
    return apk
}
