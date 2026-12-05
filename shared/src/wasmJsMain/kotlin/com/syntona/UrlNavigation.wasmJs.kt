@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.syntona

import kotlinx.browser.window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import org.w3c.dom.events.Event
import kotlin.js.Promise

/**
 * Key of the URL fragment that carries a shared patch.
 *
 * The payload lives in the fragment rather than the query string because browsers never send the
 * fragment to the server, so a shared patch does not end up in web server logs on the way.
 */
private const val PATCH_FRAGMENT_KEY = "patch="

/**
 * Length past which a link starts getting wrapped or truncated by mail clients and chat apps.
 * Browsers themselves accept far longer URLs, so this is a warning threshold, not a hard limit.
 */
private const val SAFE_URL_LENGTH = 2000

@JsName("decodeURIComponent")
private external fun decodeURIComponent(encodedURI: String): String

@JsName("encodeURIComponent")
private external fun encodeURIComponent(str: String): String

/**
 * Compresses with raw DEFLATE and encodes base64url.
 *
 * The browser already ships a tuned zlib behind `CompressionStream`, so there is no compressor to
 * write or maintain here. base64url keeps the result safe to paste into a URL without escaping:
 * `+/` become `-_`, and `=` padding is dropped and rebuilt on the way back in.
 */
@JsFun("""async (text) => {
    const bytes = new TextEncoder().encode(text);
    const stream = new Blob([bytes]).stream().pipeThrough(new CompressionStream('deflate-raw'));
    const buffer = await new Response(stream).arrayBuffer();
    const view = new Uint8Array(buffer);
    const chunks = [];
    const CHUNK = 8192;
    for (let i = 0; i < view.length; i += CHUNK) {
        chunks.push(String.fromCharCode.apply(null, view.subarray(i, i + CHUNK)));
    }
    return btoa(chunks.join('')).replace(/\+/g, '-').replace(/\//g, '_').replace(/=/g, '');
}""")
private external fun jsDeflateToBase64Url(text: String): Promise<JsString>

/** Inverse of [jsDeflateToBase64Url]. Rejects if invalid base64url DEFLATE or if inflated bytes exceed [maxBytes]. */
@JsFun("""async (payload, maxBytes) => {
    if (typeof payload !== 'string' || payload.length === 0 || payload.length % 4 === 1 || !/^[A-Za-z0-9_-]+$/.test(payload)) {
        throw new Error('Invalid base64url payload');
    }
    let base64 = payload.replace(/-/g, '+').replace(/_/g, '/');
    while (base64.length % 4 !== 0) base64 += '=';
    const binary = atob(base64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
    const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
    const reader = stream.getReader();
    const decoder = new TextDecoder('utf-8', { fatal: true });
    let totalBytes = 0;
    let out = '';
    try {
        while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            totalBytes += value.byteLength;
            if (totalBytes > maxBytes) {
                try { await reader.cancel(); } catch (_) {}
                throw new Error('Decompressed patch exceeds maximum allowed size');
            }
            out += decoder.decode(value, { stream: true });
        }
        out += decoder.decode();
        return out;
    } finally {
        try { reader.releaseLock(); } catch (_) {}
    }
}""")
private external fun jsInflateFromBase64Url(payload: String, maxBytes: Int): Promise<JsString>

/**
 * Copies to the clipboard, reporting whether it worked.
 *
 * Deliberately only the async Clipboard API: the older `document.execCommand('copy')` route needs a
 * focused `<textarea>`, and stealing focus away from the Compose canvas is what broke keyboard
 * shortcuts on the web before.
 */
@JsFun("""async (text) => {
    try {
        if (typeof navigator === 'undefined' || !navigator.clipboard || typeof navigator.clipboard.writeText !== 'function') {
            return false;
        }
        await navigator.clipboard.writeText(text);
        return true;
    } catch (_) {
        return false;
    }
}""")
private external fun jsCopyToClipboard(text: String): Promise<JsBoolean>

@JsFun("""() => {
    try {
        return typeof CompressionStream !== 'undefined' &&
            typeof DecompressionStream !== 'undefined' &&
            typeof navigator !== 'undefined' && !!navigator.clipboard;
    } catch (_) {
        return false;
    }
}""")
private external fun jsIsShareSupported(): Boolean

actual fun isShareUrlAvailable(): Boolean = try {
    jsIsShareSupported()
} catch (_: Throwable) {
    false
}

actual suspend fun sharePatchUrl(json: String): ShareUrlResult {
    val payload = try {
        jsDeflateToBase64Url(json).await<JsString>().toString()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        println("Failed to compress patch for sharing: ${e.message}")
        return ShareUrlResult(url = null, copiedToClipboard = false)
    }

    // Built from origin + pathname so any fragment or query already on the page is dropped rather
    // than concatenated. The address bar is left alone: replacing it would mean a reload restores
    // this snapshot instead of whatever the user goes on to do.
    val url = window.location.origin + window.location.pathname + "#" + PATCH_FRAGMENT_KEY + payload

    val copied = try {
        jsCopyToClipboard(url).await<JsBoolean>().toBoolean()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }

    val warning = if (url.length > SAFE_URL_LENGTH) {
        "This patch makes a ${url.length} character link. Some mail and chat apps break links " +
            "that long, so send it as a file if it does not survive the trip."
    } else {
        null
    }
    return ShareUrlResult(url, copied, warning)
}

actual suspend fun getUrlEncodedPatchJson(): String? {
    val hash = try {
        window.location.hash.removePrefix("#")
    } catch (_: Throwable) {
        return null
    }
    if (!hash.startsWith(PATCH_FRAGMENT_KEY)) return null
    val payload = hash.removePrefix(PATCH_FRAGMENT_KEY)
    if (!isValidBase64UrlPayload(payload)) return null
    return try {
        jsInflateFromBase64Url(payload, MAX_DECOMPRESSED_URL_PATCH_BYTES).await<JsString>().toString().ifEmpty { null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        println("Could not decode the patch in this URL: ${e.message}")
        null
    }
}

actual fun observeUrlPatchChanges(onChange: () -> Unit): () -> Unit {
    // "hashchange" is what the browser fires instead of navigating when a pasted URL differs from
    // the current one only in its fragment. "popstate" covers the back and forward buttons.
    val listener: (Event) -> Unit = { onChange() }
    try {
        window.addEventListener("hashchange", listener)
        window.addEventListener("popstate", listener)
    } catch (_: Throwable) {}
    return {
        try {
            window.removeEventListener("hashchange", listener)
            window.removeEventListener("popstate", listener)
        } catch (_: Throwable) {}
    }
}

actual fun getUrlPatchPath(): String? {
    val search = try {
        window.location.search
    } catch (_: Throwable) {
        return null
    }
    if (search.isEmpty()) return null
    val query = search.removePrefix("?")
    if (query.isEmpty()) return null

    val params = query.split("&")
    for (param in params) {
        val parts = param.split("=", limit = 2)
        if (parts.size == 2 && (parts[0] == "patch" || parts[0] == "path")) {
            return try { decodeURIComponent(parts[1]) } catch (_: Throwable) { parts[1] }
        }
        if (parts.size == 1 && parts[0].isNotEmpty()) {
            val decoded = try { decodeURIComponent(parts[0]) } catch (_: Throwable) { parts[0] }
            if (decoded.startsWith("examples/") || decoded.startsWith("tutorials/") || decoded.startsWith("help/")) {
                return decoded
            }
        }
    }
    return null
}

actual fun setUrlPatchPath(path: String?) {
    try {
        val currentPath = window.location.pathname
        val displayPath = path?.let {
            if (it.endsWith(".json")) it.removeSuffix(".json") + SYNTONA_FILE_SUFFIX else it
        }
        val newUrl = if (displayPath != null) {
            val encoded = encodeURIComponent(displayPath).replace("%2F", "/")
            "$currentPath?patch=$encoded"
        } else {
            currentPath
        }
        window.history.replaceState(null, "", newUrl)
    } catch (_: Throwable) {}
}

actual fun openUrlInBrowser(url: String) {
    val trimmed = url.trim()
    if (!isAllowedExternalUrl(trimmed)) return
    try {
        window.open(trimmed, "_blank", "noopener,noreferrer")
    } catch (e: Throwable) {
        println("Failed to open URL: ${e.message}")
    }
}
