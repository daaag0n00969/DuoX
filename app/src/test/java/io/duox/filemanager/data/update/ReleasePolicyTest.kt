package io.duox.filemanager.data.update

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReleasePolicyTest {
    private val hash = "a".repeat(64)
    private val signer = "b".repeat(64)

    private fun release(tag: String = "v0.2.0", draft: Boolean = false, pre: Boolean = false,
                        name: String = "DuoX-v0.2.0.apk", size: Long = 123,
                        digest: String? = "sha256:" + hash,
                        url: String = "https://github.com/daaag0n00969/DuoX/releases/download/v0.2.0/DuoX-v0.2.0.apk",
                        duplicate: Boolean = false): String {
        val asset = buildJsonObject {
            put("name", name); put("size", size); put("state", "uploaded")
            if (digest != null) put("digest", digest)
            put("browser_download_url", url)
        }
        return buildJsonObject {
            put("tag_name", tag); put("draft", draft); put("prerelease", pre)
            put("assets", buildJsonArray { add(asset); if (duplicate) add(asset) })
        }.toString()
    }

    private fun reject(problem: UpdateProblem = UpdateProblem.INVALID_RELEASE, action: () -> Unit) {
        try { action(); fail("Expected " + problem) }
        catch (e: UpdateException) { assertEquals(problem, e.problem) }
    }

    @Test fun stableVersionComparisonUsesNumericParts() {
        assertTrue(StableVersion.parse("0.10.0")!! > StableVersion.parse("0.9.9")!!)
        assertEquals(200L, StableVersion.parse("0.2.0")!!.code)
        for (invalid in listOf("0.1.0-debug", "01.2.3", "0.100.1", "0.1.100", "300000.0.0", "0.0.0"))
            assertNull(invalid, StableVersion.parse(invalid))
    }
    @Test fun exactStableAssetOnly() {
        val asset = ReleasePolicy.select(release(), "0.1.0", 100L)!!
        assertEquals("DuoX-v0.2.0.apk", asset.name)
        assertEquals(123L, asset.size); assertEquals(hash, asset.sha256)
        assertNull(ReleasePolicy.select(release(), "0.2.0", 200L))
        assertNull(ReleasePolicy.select(release(), "0.3.0", 300L))
    }
    @Test fun rejectsDraftPrereleaseAndDowngradeCode() {
        reject { ReleasePolicy.select(release(draft = true), "0.1.0", 100L) }
        reject { ReleasePolicy.select(release(pre = true), "0.1.0", 100L) }
        reject { ReleasePolicy.select(release(tag = "v0.2.0-rc.1"), "0.1.0", 100L) }
        reject { ReleasePolicy.select(release(), "0.1.0", 200L) }
        reject(UpdateProblem.NOT_RELEASE) { ReleasePolicy.select(release(), "0.1.0-debug", 1L) }
    }
    @Test fun rejectsUnsignedDebugMalformedAndOversizedAssets() {
        for (bad in listOf(release(name = "DuoX-v0.2.0-debug.apk"),
            release(name = "DuoX-v0.2.0-unsigned.apk"), release(size = 0), release(size = MAX_APK + 1),
            release(digest = null), release(digest = "sha256:xyz"), release(duplicate = true),
            release(url = "https://evil.example/DuoX-v0.2.0.apk"), "{}")) {
            reject { ReleasePolicy.select(bad, "0.1.0", 100L) }
        }
    }
    @Test fun redirectNeverAcceptsUnapprovedOrigin() {
        assertEquals("release-assets.githubusercontent.com", ReleasePolicy.redirect("https://release-assets.githubusercontent.com/download?x=1").host)
        for (url in listOf("http://release-assets.githubusercontent.com/x",
            "https://release-assets.githubusercontent.com.evil.example/x", "https://user@release-assets.githubusercontent.com/x",
            "https://objects.githubusercontent.com:444/x","https://api.github.com/x","https://github.com/x", "/relative"))
            reject { ReleasePolicy.redirect(url) }
    }
    @Test fun installedAndArchiveMustMatchPackageVersionAndPinnedSigner() {
        val asset = ReleasePolicy.select(release(), "0.1.0", 100L)!!
        fun verify(packageName: String = RELEASE_PACKAGE, versionName: String = "0.2.0",
                   code: Long = 200, installedSigner: String? = signer, archiveSigner: String? = signer,
                   pin: String = signer) = ReleasePolicy.validUpgrade(RELEASE_PACKAGE, "0.1.0", 100,
            installedSigner, packageName, versionName, code, archiveSigner, asset, pin)
        verify()
        reject(UpdateProblem.INVALID_APK) { verify(packageName = RELEASE_PACKAGE + ".debug") }
        reject(UpdateProblem.INVALID_APK) { verify(versionName = "0.2.1") }
        reject(UpdateProblem.INVALID_APK) { verify(code = 100) }
        reject(UpdateProblem.DIFFERENT_SIGNER) { verify(archiveSigner = hash) }
        reject(UpdateProblem.DIFFERENT_SIGNER) { verify(installedSigner = hash, archiveSigner = hash) }
        reject(UpdateProblem.DIFFERENT_SIGNER) { verify(pin = "") }
        reject(UpdateProblem.DIFFERENT_SIGNER) { verify(pin = PUBLIC_DEBUG_CERT_SHA256, installedSigner = PUBLIC_DEBUG_CERT_SHA256, archiveSigner = PUBLIC_DEBUG_CERT_SHA256) }
        reject(UpdateProblem.DIFFERENT_SIGNER) { verify(archiveSigner = null) }
    }
}
