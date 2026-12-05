package com.syntona

actual fun getUrlPatchPath(): String? = null

actual fun setUrlPatchPath(path: String?) {}

actual fun isShareUrlAvailable(): Boolean = false
// Sharing a patch as a link only means anything in a browser.
actual suspend fun sharePatchUrl(json: String): ShareUrlResult = ShareUrlResult(null, false)
actual suspend fun getUrlEncodedPatchJson(): String? = null

// There is no address bar to watch outside a browser.
actual fun observeUrlPatchChanges(onChange: () -> Unit): () -> Unit = {}

internal fun parseAllowedExternalUri(url: String): java.net.URI? {
    if (!isAllowedExternalUrl(url)) return null
    val uri = try {
        java.net.URI(url.trim())
    } catch (_: Exception) {
        return null
    }
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    if (uri.host.isNullOrBlank()) return null
    return uri
}

internal fun buildBrowserCommand(
    url: String,
    osName: String = System.getProperty("os.name") ?: "",
): Array<String>? {
    val uri = parseAllowedExternalUri(url) ?: return null
    val safeUrl = uri.toASCIIString()
    val os = osName.lowercase()
    return when {
        os.contains("mac") -> arrayOf("open", "--", safeUrl)
        os.contains("win") -> arrayOf("rundll32", "url.dll,FileProtocolHandler", safeUrl)
        os.contains("nix") || os.contains("nux") -> arrayOf("xdg-open", safeUrl)
        else -> null
    }
}

actual fun openUrlInBrowser(url: String) {
    val uri = parseAllowedExternalUri(url) ?: return
    try {
        if (java.awt.Desktop.isDesktopSupported()) {
            val desktop = java.awt.Desktop.getDesktop()
            if (desktop.isSupported(java.awt.Desktop.Action.BROWSE)) {
                desktop.browse(uri)
                return
            }
        }
        buildBrowserCommand(uri.toASCIIString())?.let { cmd ->
            Runtime.getRuntime().exec(cmd)
        }
    } catch (e: Exception) {
        println("Failed to open URL in browser: ${e.message}")
    }
}
