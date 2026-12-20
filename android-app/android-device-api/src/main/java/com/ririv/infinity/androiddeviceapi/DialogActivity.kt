package com.ririv.infinity.androiddeviceapi

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.EditText

class DialogActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        when (intent.getStringExtra(ApiContract.EXTRA_INPUT_METHOD)) {
            ApiContract.DIALOG_TEXT -> showTextDialog()
            else -> showConfirmDialog()
        }
    }

    private fun showConfirmDialog() {
        AlertDialog.Builder(this)
            .setTitle(intent.getStringExtra(ApiContract.EXTRA_TITLE))
            .setMessage(intent.getStringExtra(ApiContract.EXTRA_CONTENT))
            .setPositiveButton(intent.getStringExtra(ApiContract.EXTRA_POSITIVE) ?: "OK") { _, _ ->
                sendResult("""{"code":1,"confirmed":true}""")
            }
            .setNegativeButton(intent.getStringExtra(ApiContract.EXTRA_NEGATIVE) ?: "Cancel") { _, _ ->
                sendResult("""{"code":0,"confirmed":false}""")
            }
            .setOnCancelListener {
                sendResult("""{"code":0,"confirmed":false}""")
            }
            .show()
    }

    private fun showTextDialog() {
        val input = EditText(this).apply {
            hint = intent.getStringExtra(ApiContract.EXTRA_HINT)
            setText(intent.getStringExtra(ApiContract.EXTRA_VALUE).orEmpty())
            setSelection(text.length)
        }

        AlertDialog.Builder(this)
            .setTitle(intent.getStringExtra(ApiContract.EXTRA_TITLE))
            .setView(input)
            .setPositiveButton(intent.getStringExtra(ApiContract.EXTRA_POSITIVE) ?: "OK") { _, _ ->
                val escaped = JSONObjectEscaper.escape(input.text?.toString().orEmpty())
                sendResult("""{"code":1,"text":"$escaped"}""")
            }
            .setNegativeButton(intent.getStringExtra(ApiContract.EXTRA_NEGATIVE) ?: "Cancel") { _, _ ->
                sendResult("""{"code":0,"text":""}""")
            }
            .setOnCancelListener {
                sendResult("""{"code":0,"text":""}""")
            }
            .show()
    }

    private fun sendResult(payload: String) {
        ResultReturner.returnData(intent) { out -> out.print(payload) }
        finish()
    }
}
