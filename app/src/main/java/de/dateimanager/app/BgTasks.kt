package de.dateimanager.app

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicLong

/** Ein laufender Hintergrundprozess (für die Glocke oben rechts). progress < 0 = unbestimmt. */
class BgTask internal constructor(val id: Long, val title: String) {
    var detail by mutableStateOf("")
    var progress by mutableStateOf(-1f)
}

/** Liste aller laufenden Hintergrundprozesse. Darf von jedem Thread aus benutzt werden. */
object BgTasks {
    val list = mutableStateListOf<BgTask>()
    private val main = Handler(Looper.getMainLooper())
    private val ids = AtomicLong(0L)

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    fun start(title: String): BgTask {
        val t = BgTask(ids.incrementAndGet(), title)
        onMain { list.add(t) }
        return t
    }

    fun update(t: BgTask, detail: String, progress: Float = -1f) {
        onMain {
            t.detail = detail
            t.progress = progress
        }
    }

    fun end(t: BgTask) {
        onMain { list.remove(t) }
    }
}
