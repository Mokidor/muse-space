package top.niunaijun.blackboxa.view.main

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

class WelcomeActivity : AppCompatActivity() {

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        jump()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Skip eager full-device app/icon pre-scanning on cold start; ListActivity loads lazily on demand.
        jump()
    }

    private fun jump() {
        MainActivity.start(this)
        finish()
    }
}
