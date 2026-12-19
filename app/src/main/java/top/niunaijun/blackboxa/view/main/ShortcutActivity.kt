package top.niunaijun.blackboxa.view.main

import top.niunaijun.blackbox.SpaceTrace
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.data.AppsRepository

class ShortcutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)

        dispatch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatch(intent)
    }

    private fun dispatch(request: Intent) {
        if (android.os.Build.VERSION.SDK_INT >= 34 && SpaceTrace.shortcuts()) TabLab.cancelTap()
        val pkg = request.getStringExtra("pkg")
        val userID = request.getIntExtra("userId", -1)
        val targetUri = request.getStringExtra("target_intent_uri")

        lifecycleScope.launch {
            if (!pkg.isNullOrBlank() && userID >= 0) {
                withContext(Dispatchers.IO) {
                    try {
                        val core = BlackBoxCore.get()
                        if (AppsRepository.requiresGms(pkg, userID) &&
                            core.isSupportGms &&
                            !core.isInstallGms(userID)
                        ) {
                            Log.i(TAG, "Auto-installing GMS before shortcut launch user=$userID pkg=$pkg")
                            core.installGms(userID)
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "Auto-install GMS skipped for shortcut user=$userID: ${t.message}")
                    }
                    if (targetUri == null) {
                        // App shortcuts created by Muse Space intentionally have no deep link.
                        Log.d(TAG, "App shortcut user=$userID")
                        SpaceTrace.event(pkg, userID, "click.launcher", null)
                        BlackBoxCore.get().launchApk(pkg, userID)
                    } else {
                        try {
                            val target = Intent.parseUri(targetUri, Intent.URI_INTENT_SCHEME)
                            SpaceTrace.event(pkg, userID, "click.parsed", target)
                            if (target.component == null && target.`package`.isNullOrBlank()) {
                                target.`package` = pkg
                            }
                            // ActivityStack's task-to-front fast path ignores extras. Require
                            // delivery even when only the Space parameter has changed.
                            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            Log.d(TAG, "Target user=$userID data=${target.data != null} extras=${target.extras != null}")
                            SpaceTrace.event(pkg, userID, "click.dispatch", target)
                            BlackBoxCore.get().startActivity(target, userID)
                        } catch (e: Exception) {
                            Log.w(TAG, "Invalid shortcut target for user=$userID: ${e.javaClass.simpleName}")
                        }
                    }
                }
            }
            if (intent === request) {
                finish()
                overridePendingTransition(0, 0)
            }
        }
    }

    companion object {
        private const val TAG = "ShortcutActivity"
    }
}
