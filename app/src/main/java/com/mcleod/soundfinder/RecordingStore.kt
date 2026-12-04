package com.mcleod.soundfinder

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Saves the "My Recording" model in the app's private storage. The file holds only the MFCC
 * numbers from RecordingMatcher, never audio, and is removed with the app.
 */
object RecordingStore {
    private const val TAG = "RecordingStore"
    private const val FILE = "my_recording.bin"

    /** Bumped on every save/delete so the listener knows to reload. */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    fun exists(ctx: Context): Boolean = file(ctx).isFile

    fun load(ctx: Context): RecordingMatcher.Model? = try {
        file(ctx).takeIf { it.isFile }?.readBytes()?.let(RecordingMatcher::decode)
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read saved recording", e)
        null
    }

    fun save(ctx: Context, model: RecordingMatcher.Model) {
        val f = file(ctx)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.writeBytes(RecordingMatcher.encode(model))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        _generation.value++
    }

    fun delete(ctx: Context) {
        file(ctx).delete()
        _generation.value++
    }
}
