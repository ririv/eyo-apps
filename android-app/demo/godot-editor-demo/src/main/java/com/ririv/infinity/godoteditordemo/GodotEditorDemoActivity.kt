package com.ririv.infinity.godoteditordemo

import android.app.Activity
import android.os.Bundle
import com.ririv.infinity.godoteditor.GodotEditor
import com.ririv.infinity.godotplayer.GodotPlayer

/** Minimal test host for the embedded editor. */
class GodotEditorDemoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent.action) {
            "com.ririv.infinity.PLAY_GODOT_PACK" -> GodotPlayer.pickPack(this)
            else -> GodotEditor.open(this)
        }
        finish()
    }
}
