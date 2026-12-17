package com.tomer629.supertom.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

private const val archive = "sherpa-onnx-streaming-zipformer-en-20M-2023-02-17-mobile"
private const val hash = "753a5362538539212442efbfb8dd5748db82e35e7deaec5330f49c56e81e40fd"
private const val suffix = "-epoch-99-avg-1"
private val files = mapOf(
    "encoder$suffix.int8.onnx" to "encoder.onnx",
    "decoder$suffix.onnx" to "decoder.onnx",
    "joiner$suffix.int8.onnx" to "joiner.onnx",
    "tokens.txt" to "tokens.txt"
)

class OfflineModel(context: Context) {
    private val root = File(context.noBackupFilesDir, archive)
    val ready get() = files.values.all { File(root, it).length() > 0 }
    fun delete() = root.deleteRecursively()

    suspend fun download(progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("model", ".bz2", root.parentFile)
        val stage = File(root.parentFile, "unpacked")
        try {
            val connection = URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$archive.tar.bz2")
                .openConnection().apply { connectTimeout = 15000; readTimeout = 30000 }
            val digest = MessageDigest.getInstance("SHA-256")
            connection.getInputStream().buffered().use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    val size = 107_569_151L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= size)
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        progress((total.toFloat()/size).coerceAtMost(1f) * .8f)
                    }
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == hash)
            stage.deleteRecursively()
            check(stage.mkdir())
            TarArchiveInputStream(BZip2CompressorInputStream(temp.inputStream().buffered())).use { tar ->
                var count = 0
                while (true) {
                    ensureActive()
                    val entry = tar.nextEntry ?: break
                    val name = files[entry.name.removePrefix("$archive/")] ?: continue
                    File(stage, name).outputStream().use { tar.copyTo(it) }
                    progress(.8f + .05f * ++count)
                }
                check(count == files.size)
            }
            delete()
            check(stage.renameTo(root))
        } finally {
            temp.delete()
            stage.deleteRecursively()
        }
    }

    fun open(): OnlineRecognizer {
        check(ready)
        fun path(name: String) = File(root, name).absolutePath
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(path("encoder.onnx"), path("decoder.onnx"), path("joiner.onnx")),
                tokens = path("tokens.txt"), numThreads = 2, modelType = "zipformer"
            ), enableEndpoint = true
        )
        return OnlineRecognizer(null, config)
    }
}
