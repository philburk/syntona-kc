@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.syntona.dataflow.editor

import com.syntona.SYNTONA_FILE_SUFFIX
import org.khronos.webgl.Int32Array
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.khronos.webgl.set

@JsFun("""(callback) => {
    function fallbackInput() {
        var input = document.createElement('input');
        input.type = 'file';
        input.accept = '.sntn,.json';
        input.style.display = 'none';
        function cleanup() {
            if (input.parentNode) input.parentNode.removeChild(input);
        }
        input.oncancel = cleanup;
        input.onchange = function(e) {
            var file = e.target.files[0];
            cleanup();
            if (!file) return;
            var reader = new FileReader();
            reader.onload = function(ev) { callback(file.name, ev.target.result); };
            reader.readAsText(file);
        };
        document.body.appendChild(input);
        input.click();
    }

    if (typeof window !== 'undefined' && window.showOpenFilePicker) {
        window.showOpenFilePicker({
            id: 'syntona_sntn',
            types: [{
                description: 'Syntona files (*.sntn, *.json)',
                accept: {
                    'application/json': ['.sntn', '.json']
                }
            }],
            multiple: false
        }).then(async function(handles) {
            if (!handles || handles.length === 0) return;
            var handle = handles[0];
            window._syntona_file_handles = window._syntona_file_handles || {};
            window._syntona_file_handles[handle.name] = handle;
            try {
                var req = indexedDB.open("syntona_fs", 1);
                req.onupgradeneeded = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.createObjectStore("file_handles");
                    }
                };
                req.onsuccess = function(e) {
                    var db = e.target.result;
                    try {
                        var tx = db.transaction("file_handles", "readwrite");
                        tx.objectStore("file_handles").put(handle, handle.name);
                        tx.oncomplete = function() { db.close(); };
                        tx.onerror = function() { db.close(); };
                        tx.onabort = function() { db.close(); };
                    } catch (txErr) {
                        console.warn("Failed to store opened file handle in IndexedDB:", txErr);
                        db.close();
                    }
                };
            } catch (e) {
                console.warn("Failed to persist file handle in IndexedDB:", e);
            }
            var file = await handle.getFile();
            var text = await file.text();
            callback(handle.name, text);
        }).catch(function(err) {
            if (err.name !== 'AbortError') {
                console.error("Open file picker failed, trying fallback:", err);
                fallbackInput();
            }
        });
    } else {
        fallbackInput();
    }
}""")
private external fun jsOpenFilePicker(callback: (String, String) -> Unit)

@JsFun("""(defaultName, buildContent, callback) => {
    function fallbackDownload() {
        var content = buildContent(defaultName);
        var blob = new Blob([content], {type: 'application/json'});
        var url = URL.createObjectURL(blob);
        var a = document.createElement('a');
        a.href = url;
        a.download = defaultName;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        setTimeout(function() { URL.revokeObjectURL(url); }, 60000);
        callback(defaultName, content);
    }

    function persistHandle(handle) {
        window._syntona_file_handles = window._syntona_file_handles || {};
        window._syntona_file_handles[handle.name] = handle;
        return new Promise(function(resolve) {
            try {
                var req = indexedDB.open("syntona_fs", 1);
                req.onupgradeneeded = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.createObjectStore("file_handles");
                    }
                };
                req.onsuccess = function(e) {
                    var db = e.target.result;
                    try {
                        var tx = db.transaction("file_handles", "readwrite");
                        tx.objectStore("file_handles").put(handle, handle.name);
                        tx.oncomplete = function() { db.close(); resolve(); };
                        tx.onerror = function() { db.close(); resolve(); };
                        tx.onabort = function() { db.close(); resolve(); };
                    } catch (txErr) {
                        console.warn("Failed to store save file handle in IndexedDB:", txErr);
                        db.close();
                        resolve();
                    }
                };
                req.onerror = function() { resolve(); };
            } catch (e) {
                console.warn("Failed to persist save file handle in IndexedDB:", e);
                resolve();
            }
        });
    }

    if (typeof window !== 'undefined' && window.showSaveFilePicker) {
        window.showSaveFilePicker({
            id: 'syntona_sntn',
            suggestedName: defaultName,
            types: [{
                description: 'Syntona files (*.sntn, *.json)',
                accept: {
                    'application/json': ['.sntn', '.json']
                }
            }]
        }).then(async function(handle) {
            if (!handle) return;
            await persistHandle(handle);
            var content = buildContent(handle.name);
            var writable = await handle.createWritable();
            try {
                await writable.write(content);
                await writable.close();
            } catch (writeErr) {
                try { await writable.abort(); } catch (_) {}
                throw writeErr;
            }
            callback(handle.name, content);
        }).catch(function(err) {
            if (err.name !== 'AbortError') {
                console.error("Save file picker failed, downloading instead:", err);
                fallbackDownload();
            }
        });
    } else {
        fallbackDownload();
    }
}""")
private external fun jsSaveFileWithPicker(
    defaultName: String,
    buildContent: (String) -> String,
    callback: (String, String) -> Unit
)

@JsFun("""(content, filename) => {
    function fallbackDownload() {
        var blob = new Blob([content], {type: 'text/plain'});
        var url = URL.createObjectURL(blob);
        var a = document.createElement('a');
        a.href = url;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        setTimeout(function() { URL.revokeObjectURL(url); }, 60000);
    }

    async function writeWithHandle(handle) {
        if (!handle) return false;
        try {
            var perm = await handle.queryPermission({ mode: 'readwrite' });
            if (perm !== 'granted') {
                perm = await handle.requestPermission({ mode: 'readwrite' });
            }
            if (perm === 'granted') {
                var writable = await handle.createWritable();
                try {
                    await writable.write(content);
                    await writable.close();
                } catch (writeErr) {
                    try { await writable.abort(); } catch (_) {}
                    throw writeErr;
                }
                return true;
            }
        } catch (err) {
            console.warn("Direct write to disk handle failed, downloading instead:", err);
        }
        return false;
    }

    var key = filename.split('/').pop().split('\\').pop();
    var memHandle = (typeof window !== 'undefined' && window._syntona_file_handles)
        ? window._syntona_file_handles[key]
        : null;
    if (memHandle) {
        writeWithHandle(memHandle).then(function(ok) {
            if (!ok) fallbackDownload();
        });
        return;
    }

    try {
        var req = indexedDB.open("syntona_fs", 1);
        req.onupgradeneeded = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.createObjectStore("file_handles");
            }
        };
        req.onsuccess = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.close();
                fallbackDownload();
                return;
            }
            try {
                var tx = db.transaction("file_handles", "readonly");
                var getReq = tx.objectStore("file_handles").get(key);
                var handle = null;
                getReq.onsuccess = function() {
                    handle = getReq.result || null;
                };
                tx.oncomplete = async function() {
                    db.close();
                    if (handle) {
                        window._syntona_file_handles = window._syntona_file_handles || {};
                        window._syntona_file_handles[key] = handle;
                        if (await writeWithHandle(handle)) return;
                    }
                    fallbackDownload();
                };
                tx.onerror = function() { db.close(); fallbackDownload(); };
                tx.onabort = function() { db.close(); fallbackDownload(); };
            } catch (txErr) {
                db.close();
                fallbackDownload();
            }
        };
        req.onerror = function() { fallbackDownload(); };
    } catch (e) {
        fallbackDownload();
    }
}""")
private external fun jsSaveFileDirect(content: String, filename: String)

@JsFun("""(path, callback) => {
    var key = path.split('/').pop().split('\\').pop();

    function deleteStaleHandle(k) {
        try {
            if (typeof window !== 'undefined' && window._syntona_file_handles) {
                delete window._syntona_file_handles[k];
            }
            var req = indexedDB.open("syntona_fs", 1);
            req.onupgradeneeded = function(e) {
                var db = e.target.result;
                if (!db.objectStoreNames.contains("file_handles")) {
                    db.createObjectStore("file_handles");
                }
            };
            req.onsuccess = function(e) {
                var db = e.target.result;
                if (!db.objectStoreNames.contains("file_handles")) {
                    db.close();
                    return;
                }
                try {
                    var tx = db.transaction("file_handles", "readwrite");
                    tx.objectStore("file_handles").delete(k);
                    tx.oncomplete = function() { db.close(); };
                    tx.onerror = function() { db.close(); };
                    tx.onabort = function() { db.close(); };
                } catch (txErr) {
                    db.close();
                }
            };
        } catch (err) {
            console.warn("Failed to remove stale file handle:", k, err);
        }
    }

    async function readFromHandle(handle) {
        if (!handle) {
            callback(null);
            return;
        }
        try {
            var perm = await handle.queryPermission({ mode: 'read' });
            if (perm !== 'granted') {
                perm = await handle.requestPermission({ mode: 'read' });
            }
            if (perm !== 'granted') {
                console.warn("Permission denied by user to read file from disk:", key);
                callback(null);
                return;
            }
            var file = await handle.getFile();
            var text = await file.text();
            callback(text);
        } catch (err) {
            console.error("Error reading file directly from disk:", key, err);
            if (err && err.name === 'NotFoundError') {
                deleteStaleHandle(key);
            }
            callback(null);
        }
    }

    var memHandle = (typeof window !== 'undefined' && window._syntona_file_handles)
        ? window._syntona_file_handles[key]
        : null;
    if (memHandle) {
        readFromHandle(memHandle);
        return;
    }

    try {
        var req = indexedDB.open("syntona_fs", 1);
        req.onupgradeneeded = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.createObjectStore("file_handles");
            }
        };
        req.onsuccess = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.close();
                console.warn("No file_handles store found in IndexedDB");
                callback(null);
                return;
            }
            try {
                var tx = db.transaction("file_handles", "readonly");
                var getReq = tx.objectStore("file_handles").get(key);
                var handle = null;
                getReq.onsuccess = function() {
                    handle = getReq.result || null;
                };
                tx.oncomplete = function() {
                    db.close();
                    if (!handle) {
                        console.warn("No FileSystemFileHandle found in IndexedDB for:", key);
                        callback(null);
                        return;
                    }
                    window._syntona_file_handles = window._syntona_file_handles || {};
                    window._syntona_file_handles[key] = handle;
                    readFromHandle(handle);
                };
                tx.onerror = function(err) {
                    db.close();
                    console.error("IndexedDB transaction error for key:", key, err);
                    callback(null);
                };
                tx.onabort = function() {
                    db.close();
                    callback(null);
                };
            } catch (txErr) {
                db.close();
                console.error("IndexedDB transaction failed for key:", key, txErr);
                callback(null);
            }
        };
        req.onerror = function(err) {
            console.error("IndexedDB open error:", err);
            callback(null);
        };
    } catch (err) {
        console.error("Failed to access IndexedDB:", err);
        callback(null);
    }
}""")
private external fun jsReadRecentFileFromDisk(path: String, callback: (String?) -> Unit)

@JsFun("""(pathsNewlineSeparated, callback) => {
    var paths = pathsNewlineSeparated.split('\n').filter(Boolean);
    if (paths.length === 0) {
        callback('');
        return;
    }
    var keys = paths.map(function(p) { return p.split('/').pop().split('\\').pop(); });
    var handleByIndex = new Array(paths.length);
    var missingIndices = [];
    var memMap = (typeof window !== 'undefined' && window._syntona_file_handles)
        ? window._syntona_file_handles
        : null;
    for (var i = 0; i < keys.length; i++) {
        if (memMap && memMap[keys[i]]) {
            handleByIndex[i] = memMap[keys[i]];
        } else {
            missingIndices.push(i);
        }
    }

    function deleteStaleHandles(staleKeys) {
        if (!staleKeys || staleKeys.length === 0) return;
        try {
            if (typeof window !== 'undefined' && window._syntona_file_handles) {
                staleKeys.forEach(function(k) { delete window._syntona_file_handles[k]; });
            }
            var req = indexedDB.open("syntona_fs", 1);
            req.onupgradeneeded = function(e) {
                var db = e.target.result;
                if (!db.objectStoreNames.contains("file_handles")) {
                    db.createObjectStore("file_handles");
                }
            };
            req.onsuccess = function(e) {
                var db = e.target.result;
                if (!db.objectStoreNames.contains("file_handles")) {
                    db.close();
                    return;
                }
                try {
                    var tx = db.transaction("file_handles", "readwrite");
                    var store = tx.objectStore("file_handles");
                    staleKeys.forEach(function(k) { store.delete(k); });
                    tx.oncomplete = function() { db.close(); };
                    tx.onerror = function() { db.close(); };
                    tx.onabort = function() { db.close(); };
                } catch (txErr) {
                    db.close();
                }
            };
        } catch (err) {
            console.warn("Failed to delete stale handles from IndexedDB:", err);
        }
    }

    async function evaluateHandles(handles) {
        var staleKeys = [];
        var keep = await Promise.all(handles.map(async function(handle, i) {
            if (!handle) return false;
            try {
                var perm = await handle.queryPermission({ mode: 'read' });
                if (perm === 'granted') {
                    try {
                        await handle.getFile();
                        return true;
                    } catch (fileErr) {
                        staleKeys.push(keys[i]);
                        return false;
                    }
                }
                if (perm === 'prompt') {
                    return true;
                }
                return false;
            } catch (err) {
                return false;
            }
        }));
        if (staleKeys.length > 0) {
            deleteStaleHandles(staleKeys);
        }
        callback(paths.filter(function(_, i) { return keep[i]; }).join('\n'));
    }

    if (missingIndices.length === 0) {
        evaluateHandles(handleByIndex);
        return;
    }

    try {
        var req = indexedDB.open("syntona_fs", 1);
        req.onupgradeneeded = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.createObjectStore("file_handles");
            }
        };
        req.onsuccess = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.close();
                evaluateHandles(handleByIndex);
                return;
            }
            try {
                var tx = db.transaction("file_handles", "readonly");
                var store = tx.objectStore("file_handles");
                missingIndices.forEach(function(idx) {
                    var getReq = store.get(keys[idx]);
                    getReq.onsuccess = function() {
                        if (getReq.result) {
                            handleByIndex[idx] = getReq.result;
                            window._syntona_file_handles = window._syntona_file_handles || {};
                            window._syntona_file_handles[keys[idx]] = getReq.result;
                        }
                    };
                });
                tx.oncomplete = function() {
                    db.close();
                    evaluateHandles(handleByIndex);
                };
                tx.onerror = function() {
                    db.close();
                    callback(pathsNewlineSeparated);
                };
                tx.onabort = function() {
                    db.close();
                    callback(pathsNewlineSeparated);
                };
            } catch (txErr) {
                db.close();
                evaluateHandles(handleByIndex);
            }
        };
        req.onerror = function() { evaluateHandles(handleByIndex); };
    } catch (err) {
        evaluateHandles(handleByIndex);
    }
}""")
private external fun jsFilterExistingRecentFiles(pathsNewlineSeparated: String, callback: (String) -> Unit)

actual fun showOpenFileDialog(onResult: (path: String, content: String) -> Unit) {
    jsOpenFilePicker(onResult)
}

@JsFun("""(acceptCsv, filterDescription, callback) => {
    var exts = acceptCsv.split(',').map(function(s) { return s.trim(); }).filter(Boolean);
    function fallbackInput() {
        var input = document.createElement('input');
        input.type = 'file';
        if (exts.length > 0) input.accept = exts.join(',');
        input.style.display = 'none';
        function cleanup() {
            if (input.parentNode) input.parentNode.removeChild(input);
        }
        input.oncancel = cleanup;
        input.onchange = function(e) {
            var file = e.target.files[0];
            cleanup();
            if (!file) return;
            var reader = new FileReader();
            reader.onload = function(ev) { callback(file.name, ev.target.result); };
            reader.readAsText(file);
        };
        document.body.appendChild(input);
        input.click();
    }

    if (typeof window !== 'undefined' && window.showOpenFilePicker && exts.length > 0) {
        var acceptTypes = {};
        for (var i = 0; i < exts.length; i++) {
            var ext = exts[i].toLowerCase();
            var mime = 'text/plain';
            if (ext === '.xml' || ext === '.musicxml') {
                mime = 'application/xml';
            } else if (ext === '.json' || ext === '.sntn') {
                mime = 'application/json';
            } else if (ext === '.csv') {
                mime = 'text/csv';
            }
            if (!acceptTypes[mime]) acceptTypes[mime] = [];
            acceptTypes[mime].push(exts[i]);
        }
        window.showOpenFilePicker({
            types: [{
                description: filterDescription,
                accept: acceptTypes
            }],
            multiple: false
        }).then(async function(handles) {
            if (!handles || handles.length === 0) return;
            var handle = handles[0];
            var file = await handle.getFile();
            var text = await file.text();
            callback(handle.name, text);
        }).catch(function(err) {
            if (err.name !== 'AbortError') {
                console.error("Open text file picker failed, trying fallback:", err);
                fallbackInput();
            }
        });
    } else {
        fallbackInput();
    }
}""")
private external fun jsOpenTextFilePicker(
    acceptCsv: String,
    filterDescription: String,
    callback: (String, String) -> Unit,
)

actual fun showOpenTextFileDialog(
    extensions: List<String>,
    filterDescription: String,
    dialogTitle: String,
    onResult: (path: String, content: String) -> Unit,
) {
    val acceptCsv = extensions.joinToString(",") { ext ->
        val clean = ext.removePrefix(".")
        if (clean.isEmpty()) "" else ".$clean"
    }
    jsOpenTextFilePicker(acceptCsv, filterDescription, onResult)
}

actual fun showSaveFileDialog(
    defaultName: String,
    buildContent: (path: String) -> String,
    onSaved: (path: String, content: String) -> Unit
) {
    jsSaveFileWithPicker(defaultName, buildContent, onSaved)
}

@JsFun("""(defaultName, extension, dialogTitle, callback) => {
    var cleanExt = extension.replace(/^\./, '');
    var initialName = defaultName.endsWith('.' + cleanExt) ? defaultName : defaultName + '.' + cleanExt;

    function fallback() {
        callback(initialName);
    }

    if (typeof window !== 'undefined' && window.showSaveFilePicker) {
        var desc = 'Source files (*.' + cleanExt + ')';
        var acceptTypes = {};
        if (cleanExt === 'kt') {
            desc = 'Kotlin source files (*.kt)';
            acceptTypes['text/plain'] = ['.kt'];
        } else if (cleanExt === 'java') {
            desc = 'Java source files (*.java)';
            acceptTypes['text/plain'] = ['.java'];
        } else if (cleanExt === 'musicxml' || cleanExt === 'xml') {
            desc = 'MusicXML files (*.musicxml, *.xml)';
            acceptTypes['application/xml'] = ['.musicxml', '.xml'];
        } else {
            acceptTypes['text/plain'] = ['.' + cleanExt];
        }

        window.showSaveFilePicker({
            suggestedName: initialName,
            types: [{
                description: desc,
                accept: acceptTypes
            }]
        }).then(async function(handle) {
            if (!handle) return;
            try {
                var req = indexedDB.open("syntona_fs", 1);
                req.onupgradeneeded = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.createObjectStore("file_handles");
                    }
                };
                req.onsuccess = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.close();
                        callback(handle.name);
                        return;
                    }
                    try {
                        var tx = db.transaction("file_handles", "readwrite");
                        tx.objectStore("file_handles").put(handle, handle.name);
                        tx.oncomplete = function() {
                            db.close();
                            callback(handle.name);
                        };
                        tx.onerror = function(err) {
                            db.close();
                            console.warn("Failed to store export handle in IndexedDB:", err);
                            callback(handle.name);
                        };
                        tx.onabort = function() {
                            db.close();
                            callback(handle.name);
                        };
                    } catch (txErr) {
                        db.close();
                        console.warn("Failed to store export handle in IndexedDB:", txErr);
                        callback(handle.name);
                    }
                };
                req.onerror = function(err) {
                    console.warn("Failed to open IndexedDB for export:", err);
                    callback(handle.name);
                };
            } catch (e) {
                console.warn("Failed to persist export file handle in IndexedDB:", e);
                callback(handle.name);
            }
        }).catch(function(err) {
            if (err.name !== 'AbortError') {
                console.error("Export save file picker failed, falling back:", err);
                fallback();
            }
        });
    } else {
        fallback();
    }
}""")
private external fun jsExportSourceFilePicker(
    defaultName: String,
    extension: String,
    dialogTitle: String,
    callback: (String) -> Unit
)

actual fun showExportSourceFileDialog(
    defaultName: String,
    extension: String,
    dialogTitle: String,
    onChosen: (path: String) -> Unit
) {
    jsExportSourceFilePicker(defaultName, extension, dialogTitle, onChosen)
}

actual fun isSaveAsResourceAvailable(): Boolean = false

actual fun showSaveAsResourceFileDialog(content: String, defaultName: String, onSaved: (path: String) -> Unit) {}

actual fun saveFileDirect(path: String, content: String) {
    jsSaveFileDirect(content, path)
}

actual fun saveResourceFileDirect(relativePath: String, content: String) {}

actual fun readRecentPatchFile(path: String, onResult: (content: String?) -> Unit) {
    jsReadRecentFileFromDisk(path, onResult)
}

actual fun filterExistingRecentPatchFiles(
    paths: List<String>,
    onResult: (existingPaths: List<String>) -> Unit
) {
    if (paths.isEmpty()) {
        onResult(emptyList())
        return
    }
    jsFilterExistingRecentFiles(paths.joinToString("\n")) { filtered ->
        onResult(filtered.lineSequence().filter { it.isNotEmpty() }.toList())
    }
}

private const val MAX_BINARY_CACHE_ENTRIES = 16
private const val MAX_BINARY_CACHE_BYTES = 32L * 1024L * 1024L

private val binaryFileCache = LinkedHashMap<String, ByteArray>()
private var binaryFileCacheBytes = 0L

private fun normalizeBinaryCacheKey(path: String): String = path.replace('\\', '/')

fun cacheBinaryFile(path: String, bytes: ByteArray) {
    val key = normalizeBinaryCacheKey(path)
    binaryFileCache.remove(key)?.let { prev ->
        binaryFileCacheBytes -= prev.size.toLong()
    }
    while (binaryFileCache.isNotEmpty() &&
        (binaryFileCache.size >= MAX_BINARY_CACHE_ENTRIES || binaryFileCacheBytes + bytes.size > MAX_BINARY_CACHE_BYTES)
    ) {
        val eldestKey = binaryFileCache.keys.first()
        val eldest = binaryFileCache.remove(eldestKey)
        if (eldest != null) {
            binaryFileCacheBytes -= eldest.size.toLong()
        }
    }
    if (bytes.size.toLong() <= MAX_BINARY_CACHE_BYTES) {
        binaryFileCache[key] = bytes
        binaryFileCacheBytes += bytes.size.toLong()
    }
}

@JsFun("""(defaultName, callback) => {
    var cleanName = defaultName.endsWith('.wav') ? defaultName : defaultName + '.wav';

    function fallback() {
        callback(cleanName);
    }

    if (typeof window !== 'undefined' && window.showSaveFilePicker) {
        window.showSaveFilePicker({
            id: 'syntona_wav',
            suggestedName: cleanName,
            types: [{
                description: 'WAV audio files (*.wav)',
                accept: {
                    'audio/wav': ['.wav']
                }
            }]
        }).then(async function(handle) {
            if (!handle) return;
            try {
                window._syntona_file_handles = window._syntona_file_handles || {};
                window._syntona_file_handles[handle.name] = handle;

                var req = indexedDB.open("syntona_fs", 1);
                req.onupgradeneeded = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.createObjectStore("file_handles");
                    }
                };
                req.onsuccess = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.close();
                        callback(handle.name);
                        return;
                    }
                    try {
                        var tx = db.transaction("file_handles", "readwrite");
                        tx.objectStore("file_handles").put(handle, handle.name);
                        tx.oncomplete = function() {
                            db.close();
                            callback(handle.name);
                        };
                        tx.onerror = function(err) {
                            db.close();
                            console.warn("Failed to store wav handle in IndexedDB:", err);
                            callback(handle.name);
                        };
                        tx.onabort = function() {
                            db.close();
                            callback(handle.name);
                        };
                    } catch (txErr) {
                        db.close();
                        console.warn("Failed to store wav handle in IndexedDB:", txErr);
                        callback(handle.name);
                    }
                };
                req.onerror = function(err) {
                    console.warn("Failed to open IndexedDB for wav save:", err);
                    callback(handle.name);
                };
            } catch (e) {
                console.warn("Failed to persist wav file handle:", e);
                callback(handle.name);
            }
        }).catch(function(err) {
            if (err.name !== 'AbortError') {
                console.error("WAV save file picker failed, falling back:", err);
                fallback();
            }
        });
    } else {
        fallback();
    }
}""")
private external fun jsChooseWavRecordFile(defaultName: String, callback: (String) -> Unit)

actual fun chooseWavRecordFile(defaultName: String, onSelected: (path: String) -> Unit) {
    jsChooseWavRecordFile(defaultName, onSelected)
}

@JsFun("""(callback) => {
    function handleFile(file) {
        var reader = new FileReader();
        reader.onload = function(ev) {
            var array = new Int8Array(ev.target.result);
            callback(file.name, array);
        };
        reader.readAsArrayBuffer(file);
    }

    function fallbackInput() {
        var input = document.createElement('input');
        input.type = 'file';
        input.accept = '.wav,audio/wav';
        input.style.display = 'none';
        function cleanup() {
            if (input.parentNode) input.parentNode.removeChild(input);
        }
        input.oncancel = cleanup;
        input.onchange = function(e) {
            var file = e.target.files[0];
            cleanup();
            if (!file) return;
            handleFile(file);
        };
        document.body.appendChild(input);
        input.click();
    }

    if (typeof window !== 'undefined' && window.showOpenFilePicker) {
        window.showOpenFilePicker({
            id: 'syntona_wav',
            types: [{
                description: 'WAV audio files (*.wav)',
                accept: {
                    'audio/wav': ['.wav']
                }
            }],
            multiple: false
        }).then(async function(handles) {
            if (!handles || handles.length === 0) return;
            var handle = handles[0];
            try {
                window._syntona_file_handles = window._syntona_file_handles || {};
                window._syntona_file_handles[handle.name] = handle;

                var req = indexedDB.open("syntona_fs", 1);
                req.onupgradeneeded = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.createObjectStore("file_handles");
                    }
                };
                req.onsuccess = function(e) {
                    var db = e.target.result;
                    if (!db.objectStoreNames.contains("file_handles")) {
                        db.close();
                        return;
                    }
                    try {
                        var tx = db.transaction("file_handles", "readwrite");
                        tx.objectStore("file_handles").put(handle, handle.name);
                        tx.oncomplete = function() { db.close(); };
                        tx.onerror = function() { db.close(); };
                        tx.onabort = function() { db.close(); };
                    } catch (txErr) {
                        db.close();
                    }
                };
            } catch (e) {
                console.warn("Failed to persist opened wav handle in IndexedDB:", e);
            }
            var file = await handle.getFile();
            var buffer = await file.arrayBuffer();
            var array = new Int8Array(buffer);
            callback(handle.name, array);
        }).catch(function(err) {
            if (err.name !== 'AbortError') {
                console.error("Open WAV file picker failed, trying fallback:", err);
                fallbackInput();
            }
        });
    } else {
        fallbackInput();
    }
}""")
private external fun jsOpenWavFilePicker(callback: (String, Int8Array) -> Unit)

private val isHostLittleEndian: Boolean by lazy {
    val probe = Int8Array(4)
    val words = Int32Array(probe.buffer, probe.byteOffset, 1)
    words[0] = 0x01020304
    probe[0] == 4.toByte()
}

actual fun chooseWavOpenFile(onSelected: (path: String) -> Unit) {
    jsOpenWavFilePicker { fileName, jsArray ->
        val total = jsArray.length
        val bytes = ByteArray(total)
        var i = 0
        if (isHostLittleEndian && total >= 4 && (jsArray.byteOffset and 3) == 0) {
            val wordCount = total / 4
            val words = Int32Array(jsArray.buffer, jsArray.byteOffset, wordCount)
            for (w in 0 until wordCount) {
                val word = words[w]
                bytes[i++] = (word and 0xFF).toByte()
                bytes[i++] = ((word ushr 8) and 0xFF).toByte()
                bytes[i++] = ((word ushr 16) and 0xFF).toByte()
                bytes[i++] = ((word ushr 24) and 0xFF).toByte()
            }
        }
        while (i < total) {
            bytes[i] = jsArray[i]
            i++
        }
        cacheBinaryFile(fileName, bytes)
        onSelected(fileName)
    }
}

actual fun readFileDirect(path: String): String? = null

actual fun readBinaryFileDirect(path: String): ByteArray? {
    val normalized = normalizeBinaryCacheKey(path)
    binaryFileCache.remove(normalized)?.let { exact ->
        binaryFileCache[normalized] = exact
        return exact
    }
    val base = normalized.substringAfterLast('/')
    val matchingKeys = binaryFileCache.keys.filter { it.substringAfterLast('/') == base }
    if (matchingKeys.size == 1) {
        val matchedKey = matchingKeys.single()
        val entry = binaryFileCache.remove(matchedKey)
        if (entry != null) {
            binaryFileCache[matchedKey] = entry
        }
        return entry
    }
    return null
}

actual fun readResourceFileDirect(relativePath: String): String? {
    val stem = relativePath.substringAfterLast('/').substringBeforeLast(".json").substringBeforeLast(SYNTONA_FILE_SUFFIX)
    return com.syntona.dataflow.registry.InstrumentRegistry.instrumentJsonCache[stem]
        ?: com.syntona.dataflow.registry.SoundRegistry.soundJsonCache[stem]
}

