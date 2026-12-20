package com.example.gbaemu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.os.Process
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import gba.Gba

/** Hosts the emulation thread while the surface exists (it is destroyed when the app is backgrounded). */
class EmulatorSurface(context: Context, private val gba: Gba) : SurfaceView(context), SurfaceHolder.Callback {
    private var thread: EmuThread? = null

    init { holder.addCallback(this) }

    override fun surfaceCreated(holder: SurfaceHolder) {
        thread = EmuThread(gba, holder).also { it.start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        thread?.running = false
        thread?.join()
        thread = null
    }
}

private class EmuThread(private val gba: Gba, private val holder: SurfaceHolder) : Thread("gba-emu") {
    @Volatile var running = true
    private val bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
    private val paint = Paint().apply { isFilterBitmap = false } // crisp pixels
    private val src = Rect(0, 0, 240, 160)

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val frameNs = 16_742_706L // 1e9 / 59.7275 Hz
        var next = System.nanoTime()
        while (running) {
            if (gba.romLoaded) {
                try {
                    gba.runFrame()
                } catch (e: Exception) {
                    Log.e("GbaEmu", "core crashed at pc=0x" + Integer.toHexString(gba.cpu.r[15]), e)
                    running = false
                }
            }
            bitmap.setPixels(gba.ppu.framebuffer, 0, 240, 0, 0, 240, 160)
            val canvas = holder.lockCanvas()
            if (canvas != null) {
                canvas.drawBitmap(bitmap, src, Rect(0, 0, canvas.width, canvas.height), paint)
                holder.unlockCanvasAndPost(canvas)
            }
            next += frameNs
            val sleepNs = next - System.nanoTime()
            if (sleepNs > 0) sleep(sleepNs / 1_000_000, (sleepNs % 1_000_000).toInt()) else next = System.nanoTime()
        }
    }
}
