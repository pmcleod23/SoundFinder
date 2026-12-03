package com.mcleod.soundfinder

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.util.Log

/**
 * Blinks the camera flash as a torch while the alarm sounds.
 *
 * Uses CameraManager.setTorchMode(), which needs no CAMERA permission and doesn't open the
 * camera. Blink rate is 1.25 Hz (400 ms on / 400 ms off): well under the 3 flashes per
 * second where flashing light becomes a photosensitive-seizure risk.
 *
 * Must be used from the thread that owns `handler` (the main thread, via Alarm).
 */
class Flashlight(context: Context, private val handler: Handler) {
    private companion object {
        const val TAG = "Flashlight"
        const val ON_MS = 400L
        const val OFF_MS = 400L
    }

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val cameraId: String? = findFlashCamera()
    private var lit = false
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            setTorch(!lit)
            handler.postDelayed(this, if (lit) ON_MS else OFF_MS)
        }
    }

    fun start() {
        if (cameraId == null || running) return
        running = true
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        if (lit) setTorch(false)
    }

    private fun setTorch(on: Boolean) {
        val id = cameraId ?: return
        try {
            cameraManager.setTorchMode(id, on)
            lit = on
        } catch (e: Exception) {
            // Camera in use by another app, or torch overheated/unavailable: skip this blink.
            Log.w(TAG, "Torch unavailable", e)
            lit = false
        }
    }

    /** Prefer the rear camera's flash; fall back to any camera that has one. */
    private fun findFlashCamera(): String? = try {
        val withFlash = cameraManager.cameraIdList.filter {
            cameraManager.getCameraCharacteristics(it)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        withFlash.firstOrNull {
            cameraManager.getCameraCharacteristics(it)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: withFlash.firstOrNull()
    } catch (e: Exception) {
        Log.w(TAG, "Can't list cameras", e)
        null
    }
}
