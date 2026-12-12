package com.example.framedrop

import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal object FrameTimingLog {
    private val writer = Executors.newSingleThreadExecutor()
    private const val HEADER =
        "session,frame,capture_ns,submit_ns,done_ns,decode_us,main_wait_us,packet_us,result,packet_ids\n"

    fun append(directory: File, row: String) {
        writer.execute {
            try {
                val file = File(directory, "zxing-frame-timing.csv")
                if (file.length() >= 4L * 1024 * 1024) {
                    val previous = File(directory, "zxing-frame-timing.previous.csv")
                    if (!file.renameTo(previous)) throw IOException("Could not rotate timing file")
                }
                file.appendText((if (file.length() == 0L) HEADER else "") + row + "\n")
            } catch (e: IOException) {
                Log.e("FrameTiming", "Could not write frame timing", e)
            }
        }
    }
}
