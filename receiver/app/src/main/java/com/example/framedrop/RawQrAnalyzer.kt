package com.example.framedrop

import android.os.Handler
import android.os.Looper
import android.os.SystemClock.elapsedRealtimeNanos
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import zxingcpp.BarcodeReader
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.CRC32

interface RawQrListener {
    fun onPacketReceived(rawData: ByteArray)
}

class RawQrAnalyzer(private val logDirectory: File, private val listener: RawQrListener) : ImageAnalysis.Analyzer {
    private val reader = BarcodeReader(BarcodeReader.Options(
        formats = setOf(BarcodeReader.Format.QR_CODE),
        maxNumberOfSymbols = 1
    ))
    private val main = Handler(Looper.getMainLooper())
    private val session = UUID.randomUUID().toString()
    private var sequence = 0L
    @Volatile private var closed = false

    // CameraX supplies the newest available image on its single analysis executor.
    override fun analyze(proxy: ImageProxy) {
        if (closed) {
            proxy.close()
            return
        }
        val prefix = "$session,${++sequence},${proxy.imageInfo.timestamp}"
        val start = elapsedRealtimeNanos()
        var result = "decode_error"
        val packets = mutableListOf<ByteArray>()
        try {
            val codes = reader.read(proxy)
            for (code in codes) {
                val data = code.bytes ?: continue
                if (data.size < 12) continue
                val length = data.size - 4
                val crc = CRC32().apply { update(data, 0, length) }
                if (crc.value.toInt() == ByteBuffer.wrap(data, length, 4).int) {
                    packets.add(data.copyOf(length))
                }
            }
            result = when {
                packets.isNotEmpty() -> "valid"
                codes.isEmpty() -> "no_qr"
                else -> "invalid_packet"
            }
        } catch (e: Exception) {
            Log.w("FrameDrop", "QR decode failed", e)
        } finally {
            val done = elapsedRealtimeNanos()
            proxy.close()
            main.post {
                val callback = elapsedRealtimeNanos()
                if (!closed) packets.forEach(listener::onPacketReceived)
                val handled = elapsedRealtimeNanos()
                val ids = packets.joinToString("|") { ByteBuffer.wrap(it).int.toString() }
                FrameTimingLog.append(logDirectory, listOf(prefix, start, done,
                    (done - start) / 1000, (callback - done) / 1000,
                    (handled - callback) / 1000, result, ids).joinToString(","))
            }
        }
    }

    fun close() {
        closed = true
    }
}
