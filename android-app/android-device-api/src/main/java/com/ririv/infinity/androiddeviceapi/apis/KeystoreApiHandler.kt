package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Collections
import javax.crypto.KeyGenerator

object KeystoreApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val action = intent.getStringExtra(ApiContract.EXTRA_ACTION) ?: ApiContract.ACTION_LIST
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        when (action) {
            ApiContract.ACTION_LIST -> {
                val aliases = JSONArray()
                Collections.list(keyStore.aliases()).sorted().forEach(aliases::put)
                ResultReturner.returnPlainText(receiver, intent, JSONObject().put("aliases", aliases).toString() + "\n")
            }

            ApiContract.ACTION_GENERATE -> {
                val alias = intent.getStringExtra(ApiContract.EXTRA_ALIAS)
                if (alias.isNullOrBlank()) {
                    ResultReturner.returnPlainText(receiver, intent, "Keystore alias is required\n")
                    return
                }
                val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                keyGenerator.init(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
                keyGenerator.generateKey()
                ResultReturner.returnPlainText(receiver, intent, JSONObject().put("generated", true).put("alias", alias).toString() + "\n")
            }

            ApiContract.ACTION_DELETE -> {
                val alias = intent.getStringExtra(ApiContract.EXTRA_ALIAS)
                if (alias.isNullOrBlank()) {
                    ResultReturner.returnPlainText(receiver, intent, "Keystore alias is required\n")
                    return
                }
                keyStore.deleteEntry(alias)
                ResultReturner.returnPlainText(receiver, intent, JSONObject().put("deleted", true).put("alias", alias).toString() + "\n")
            }

            else -> ResultReturner.returnPlainText(receiver, intent, "Unsupported keystore action: $action\n")
        }
    }
}
