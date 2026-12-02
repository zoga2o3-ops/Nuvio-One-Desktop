package com.nuvio.app.features.iptv

import com.nuvio.app.core.storage.DesktopStorage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Recorder events, written to `onetube-debug.log`.
 *
 * The recorder used to fail silently: a user reporting "it starts then stops" left nothing in the
 * debug report beyond click coordinates, so the cause could not be found. Every decision the
 * recorder makes now leaves a line here, and the debug report already ships the tail of this file.
 */
internal object IptvRecorderLog {
    private val file: Path by lazy { DesktopStorage.rootDir.resolve("onetube-debug.log") }
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun line(message: String) {
        runCatching {
            val text = "${time.format(Date())} iptv-record $message\n"
            Files.write(
                file,
                text.toByteArray(),
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND,
            )
        }
    }
}
