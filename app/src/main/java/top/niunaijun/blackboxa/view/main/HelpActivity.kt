package top.niunaijun.blackboxa.view.main

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import top.niunaijun.blackboxa.BuildConfig
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.databinding.ActivityHelpBinding
import top.niunaijun.blackboxa.view.base.BaseActivity

class HelpActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)
        initToolbar(binding.toolbarLayout.toolbar, R.string.help_title, showBack = true)
        binding.version.text = getString(R.string.help_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            binding.version.setOnLongClickListener {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Shortcut checks · oldest first")
                    .setMessage(SpaceSessions.checksForHelp())
                    .setPositiveButton(android.R.string.ok,null)
                    .show()
                true
            }
        }
        binding.repository.setOnClickListener {
            val address = Uri.parse(getString(R.string.help_repo_url))
            try {
                startActivity(Intent(Intent.ACTION_VIEW, address).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.help_no_browser, Toast.LENGTH_LONG).show()
            } catch (_: SecurityException) {
                Toast.makeText(this, R.string.help_no_browser, Toast.LENGTH_LONG).show()
            }
        }
    }
}
