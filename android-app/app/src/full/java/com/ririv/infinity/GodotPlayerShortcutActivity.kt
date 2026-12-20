package com.ririv.infinity

import android.app.Activity
import android.os.Bundle
import com.ririv.infinity.godotplayer.GodotPlayer

class GodotPlayerShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GodotPlayer.pickPack(this)
        finish()
    }
}
