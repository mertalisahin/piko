package app.mertalisahin.patches.instagram

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Runs the patch against a real Instagram APKM. Skipped unless INSTAGRAM_APKM points at one:
 * `$env:INSTAGRAM_APKM = "C:\path\to\instagram.apkm"; .\gradlew.bat :patches:test`
 */
class InstagramPatchesTest {
    @Test
    fun appliesToInstagram() {
        val apkm = System.getenv("INSTAGRAM_APKM")?.let(::File) ?: return
        val workDir = createTempDirectory("private-indicator").toFile()
        try {
            val baseApk = File(workDir, "base.apk")
            ZipFile(apkm).use { zip ->
                zip.getInputStream(zip.getEntry("base.apk")).use { input -> baseApk.outputStream().use(input::copyTo) }
            }

            Patcher(PatcherConfig(baseApk, File(workDir, "patcher"))).use { patcher ->
                patcher += setOf(privateAccountIndicatorPatch, followingListToolsPatch)
                val results = runBlocking { patcher().toList() }
                results.forEach { result -> result.exception?.let { throw it } }
                assertEquals(setOf(privateAccountIndicatorPatch, followingListToolsPatch), results.map { it.patch }.toSet())
            }
        } finally {
            workDir.deleteRecursively()
        }
    }
}
