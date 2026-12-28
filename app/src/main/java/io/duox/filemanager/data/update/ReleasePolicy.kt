package io.duox.filemanager.data.update

import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

internal const val RELEASES_URL = "https://github.com/daaag0n00969/DuoX/releases/latest"
internal const val RELEASE_API = "https://api.github.com/repos/daaag0n00969/DuoX/releases/latest"
internal const val RELEASE_PACKAGE = "io.duox.filemanager"
internal const val PUBLIC_DEBUG_CERT_SHA256 = "1129b7353fbc8e351a584eae5c5f3a7c35f7865b5d463a744b53c2b69f2072fc"
internal const val MAX_APK = 100L * 1024 * 1024

internal enum class UpdateProblem { NO_RELEASE, NETWORK, INVALID_RELEASE, INVALID_APK, DIFFERENT_SIGNER, NOT_RELEASE, STORAGE }
internal class UpdateException(val problem: UpdateProblem) : IOException(problem.name)

internal data class StableVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<StableVersion> {
    val code: Long get() = major * 10000L + minor * 100L + patch
    override fun compareTo(other: StableVersion): Int = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"
    companion object {
        private val pattern = Regex("(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]?)\\.(0|[1-9][0-9]?)")
        fun parse(value: String): StableVersion? {
            val m = pattern.matchEntire(value) ?: return null
            val v = StableVersion(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            return v.takeIf { it.code in 1..Int.MAX_VALUE.toLong() }
        }
    }
}

internal data class ReleaseAsset(val version: StableVersion, val size: Long, val sha256: String, val url: HttpUrl) {
    val name get() = "DuoX-v$version.apk"
}

internal object ReleasePolicy {
    private val digest = Regex("sha256:[a-f0-9]{64}")
    private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")
    private fun invalid(): Nothing = throw UpdateException(UpdateProblem.INVALID_RELEASE)
    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.bool(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

    fun select(raw: String, installedName: String, installedCode: Long): ReleaseAsset? {
        val installed = StableVersion.parse(installedName) ?: throw UpdateException(UpdateProblem.NOT_RELEASE)
        val root = try { Json.parseToJsonElement(raw) as? JsonObject ?: invalid() } catch (_: IllegalArgumentException) { invalid() }
        if (root.bool("draft") != false || root.bool("prerelease") != false) invalid()
        val tag = root.string("tag_name") ?: invalid()
        val version = tag.takeIf { it.startsWith("v") }?.substring(1)?.let { StableVersion.parse(it) } ?: invalid()
        if (version <= installed) return null
        if (version.code <= installedCode) invalid()
        val name = "DuoX-v$version.apk"
        val expectedUrl = "https://github.com/daaag0n00969/DuoX/releases/download/v$version/$name"
        val assets = (root["assets"] as? JsonArray ?: invalid()).mapNotNull { it as? JsonObject }
        val asset = assets.singleOrNull { it.string("name") == name } ?: invalid()
        val size = asset.number("size")?.takeIf { it in 1..MAX_APK } ?: invalid()
        val hash = asset.string("digest")?.takeIf { digest.matches(it) }?.substringAfter(":") ?: invalid()
        if (asset.string("state") != "uploaded" || asset.string("browser_download_url") != expectedUrl) invalid()
        return ReleaseAsset(version, size, hash, expectedUrl.toHttpUrlOrNull() ?: invalid())
    }

    fun redirect(location: String?): HttpUrl {
        val target = location?.toHttpUrlOrNull() ?: invalid()
        if (!target.isHttps || target.port != 443 || target.username.isNotEmpty() || target.password.isNotEmpty() ||
            target.fragment != null || target.host !in assetHosts) invalid()
        return target
    }

    fun validUpgrade(installedPackage: String, installedName: String?, installedCode: Long, installedSigner: String?,
                     archivePackage: String, archiveName: String?, archiveCode: Long, archiveSigner: String?,
                     expected: ReleaseAsset, pinnedSigner: String) {
        if (installedPackage != RELEASE_PACKAGE || installedName == null) throw UpdateException(UpdateProblem.NOT_RELEASE)
        if (archivePackage != RELEASE_PACKAGE || archiveName != expected.version.toString() ||
            archiveCode != expected.version.code || archiveCode <= installedCode ||
            StableVersion.parse(installedName)?.let { expected.version > it } != true)
            throw UpdateException(UpdateProblem.INVALID_APK)
        if (!Regex("[a-f0-9]{64}").matches(pinnedSigner) || pinnedSigner == PUBLIC_DEBUG_CERT_SHA256 || installedSigner != pinnedSigner || archiveSigner != pinnedSigner)
            throw UpdateException(UpdateProblem.DIFFERENT_SIGNER)
    }
}
