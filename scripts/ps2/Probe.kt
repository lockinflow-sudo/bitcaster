package dev.bitcaster.ps2probe

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class Probe : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            val elf = withContext(Dispatchers.IO) {
                filesDir.resolve("probe.elf").apply {
                    assets.open(name).use { input -> outputStream().use { input.copyTo(it) } }
                }
            }
            val view = GLRetroView(this@Probe, GLRetroViewData(this@Probe).apply {
                coreFilePath = "libplay_libretro_android.so"
                gameFilePath = elf.absolutePath
                rumbleEventsEnabled = false
            })
            launch { view.getGLRetroErrors().collect { Log.e("PS2Probe", "Frontend error $it") } }
            launch {
                var frames = 0
                var start = SystemClock.elapsedRealtime()
                view.getGLRetroEvents().collect {
                    if (it is GLRetroView.GLRetroEvents.FrameRendered && ++frames == 300) {
                        val now = SystemClock.elapsedRealtime()
                        Log.i("PS2Probe", "300 frontend frames in ${now - start} ms")
                        start = now
                        frames = 0
                    }
                }
            }
            lifecycle.addObserver(view)
            setContentView(view)
        }
    }
}
