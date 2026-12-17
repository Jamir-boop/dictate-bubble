package io.github.jamir_boop.dictatebubble

import android.content.Context
import java.io.File

internal object Preview {
    fun forceReady(context: Context) = File(context.filesDir, "preview-ready").exists()
}
