package com.ririv.infinity.godoteditor

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.ririv.infinity.godotplayer.GodotWindowActivity
import org.godotengine.godot.GodotActivity

object GodotEditor {
    /** Opens the editor window in the host APK. */
    fun open(host: Activity) {
        val intent = Intent(host, GodotEditorActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(GodotActivity.EXTRA_COMMAND_LINE_PARAMS, arrayOf("--project-manager"))
        host.startActivity(intent)
    }
}

internal class GodotEditorActivity : GodotWindowActivity()

class GodotEditorShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GodotEditor.open(this)
        finish()
    }
}
