package top.niunaijun.blackboxa.view.main

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore

class ShortcutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)

        val pkg = intent.getStringExtra("pkg")
        val userID = intent.getIntExtra("userId", 0)
        val targetIntentUri = intent.getStringExtra("target_intent_uri")

        lifecycleScope.launch {
            if (!pkg.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    var launchedTarget = false
                    if (!targetIntentUri.isNullOrBlank()) {
                        try {
                            val targetIntent = Intent.parseUri(targetIntentUri, Intent.URI_INTENT_SCHEME)
                            if (targetIntent.component == null && targetIntent.`package`.isNullOrBlank()) {
                                targetIntent.`package` = pkg
                            }
                            targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            BlackBoxCore.get().startActivity(targetIntent, userID)
                            launchedTarget = true
                        } catch (e: Throwable) {
                            Log.w(TAG, "Failed to launch shortcut target intent, falling back to launchApk: ${e.message}")
                        }
                    }
                    if (!launchedTarget) {
                        BlackBoxCore.get().launchApk(pkg, userID)
                    }
                }
            }
            finish()
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val TAG = "ShortcutActivity"
    }
}
