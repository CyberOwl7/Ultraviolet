package app.ultraviolet.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A newer release found on GitHub, with the APK to install. */
data class AvailableUpdate(
    val version: String,
    val versionCode: Int,
    val prerelease: Boolean,
    val notes: String,
    val pageUrl: String,
    val assetId: Long,
    val assetName: String,
    val assetSize: Long,
    /** The APK's SHA-256 in lowercase hex, as GitHub reports it (`digest`), or null for an older asset without one. */
    val sha256: String?,
)

/**
 * Which GitHub release, if any, the app should update to. Plain JVM (unit-tested): the GitHub call, download and
 * install are in [AppUpdates]. Versions compare by the versionCode app/build.gradle.kts derives from the name
 * (1.2.3-beta.4 < 1.2.3-rc.1 < 1.2.3), so the order is the one Android itself enforces on install.
 */
object UpdateCheck {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String = "",
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val body: String? = null,
        @SerialName("html_url") val pageUrl: String = "",
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(
        val id: Long = 0,
        val name: String = "",
        val size: Long = 0,
        val digest: String? = null,
    )

    /** The same formula as app/build.gradle.kts' versionCodeOf; null for a name that doesn't fit it. */
    fun versionCode(name: String): Int? {
        val m = VERSION.matchEntire(name.removePrefix("v")) ?: return null
        val (major, minor, patch, kind, n) = m.destructured
        val build = when (kind) {
            "beta" -> n.toInt().takeIf { it in 1..49 } ?: return null
            "rc" -> n.toInt().takeIf { it in 1..48 }?.let { 50 + it } ?: return null
            else -> 99
        }
        return major.toInt() * 1_000_000 + minor.toInt() * 10_000 + patch.toInt() * 100 + build
    }

    /** Every published release in GitHub's `GET /repos/{owner}/{repo}/releases` answer that has an APK. */
    fun parse(body: String): List<AvailableUpdate> =
        json.decodeFromString<List<Release>>(body).mapNotNull { r ->
            if (r.draft) return@mapNotNull null
            val version = r.tag.removePrefix("v")
            val code = versionCode(version) ?: return@mapNotNull null
            val apk = r.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) && it.id > 0 } ?: return@mapNotNull null
            AvailableUpdate(
                version = version,
                versionCode = code,
                prerelease = r.prerelease,
                notes = r.body.orEmpty().trim(),
                pageUrl = r.pageUrl,
                assetId = apk.id,
                assetName = apk.name,
                assetSize = apk.size,
                sha256 = apk.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
                    ?.takeIf { SHA256.matches(it) },
            )
        }

    /**
     * The newest release above [currentCode]; pre-releases only with [includeBetas]. [skipped] (a version the user
     * chose to skip) is passed over, but a release newer than it is still offered.
     */
    fun newest(releases: List<AvailableUpdate>, currentCode: Int, includeBetas: Boolean, skipped: String? = null): AvailableUpdate? =
        releases
            .filter { it.versionCode > currentCode && (includeBetas || !it.prerelease) && it.version != skipped }
            .maxByOrNull { it.versionCode }

    /** Whether [name] is a beta or release candidate (whose users likely want the next one too). */
    fun isPrerelease(name: String): Boolean = name.contains("-beta.") || name.contains("-rc.")

    private val VERSION = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-(beta|rc)\.(\d+))?$""")
    private val SHA256 = Regex("^[0-9a-f]{64}$")
}
