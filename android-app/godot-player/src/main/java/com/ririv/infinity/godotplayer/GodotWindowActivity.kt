package com.ririv.infinity.godotplayer

import android.content.Intent
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotActivity

/** Restarts the hosted Godot instance while preserving its launch arguments. */
abstract class GodotWindowActivity : GodotActivity() {
    override fun onGodotRestartRequested(instance: Godot) {
        runOnUiThread {
            if (instance === getGodot()) {
                val restart = Intent(this, javaClass)
                    .putExtra(EXTRA_COMMAND_LINE_PARAMS, getCommandLine().toTypedArray())
                triggerRebirth(null, restart)
            }
        }
    }
}
