package com.sarvammaya.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val RATE = 16000

/**
 * Records up to [seconds] of 16 kHz mono WAV, held in memory only. Blocks, so call it off the main thread.
 * [left] is told the seconds left, and recording ends early once [stop] is true.
 */
@SuppressLint("MissingPermission") // the screens ask for it first
fun recordWav(seconds: Int, stop: () -> Boolean, left: (Int) -> Unit): ByteArray {
    val size = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(size, RATE),
    )
    val pcm = ByteArrayOutputStream()
    val chunk = ByteArray(RATE / 5) // 100 ms
    try {
        recorder.startRecording()
        var tenths = 0
        while (tenths < seconds * 10 && !stop()) {
            val read = recorder.read(chunk, 0, chunk.size)
            check(read > 0)
            pcm.write(chunk, 0, read)
            if (++tenths % 10 == 0) left(seconds - tenths / 10)
        }
    } finally {
        recorder.release()
    }
    val data = pcm.toByteArray()
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        .put("data".toByteArray()).putInt(data.size)
    return header.array() + data
}
