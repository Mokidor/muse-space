package top.niunaijun.blackboxa.view.proxy

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.entity.proxy.AppProxyConfig
import top.niunaijun.blackbox.entity.proxy.ProxyNodeInfo
import top.niunaijun.blackbox.fake.frameworks.BProxyManager
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.databinding.ActivityProxyManagerBinding
import top.niunaijun.blackboxa.databinding.ItemProxyNodeBinding
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.base.LoadingActivity
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ProxyManagerActivity : LoadingActivity() {

    private val viewBinding: ActivityProxyManagerBinding by inflate()

    private var targetUserId: Int = -1
    private var targetPackageName: String? = null
    private var targetAppName: String? = null
    private val isAppBindMode: Boolean
        get() = !targetPackageName.isNullOrBlank() && targetUserId >= 0

    private var isProxyEnabled: Boolean = false
    private var boundNodeId: String = ""
    private var currentDisplayLabel: String = ""
    private var currentRouteSpaceGms: Boolean = true
    private var suppressSwitchCallbacks: Boolean = false

    private val nodes = mutableListOf<ProxyNodeInfo>()
    private val testingNodeIds = mutableSetOf<String>()
    private val failedNodeIds = mutableSetOf<String>()

    private lateinit var nodeAdapter: ProxyNodeAdapter
    private var batchTestJob: Job? = null
    private var batchTestToken: Long = 0L
    private var activeDialog: AlertDialog? = null

    private val openYamlDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                importNodesFromDocumentUri(uri)
            }
        }

    companion object {
        private const val TAG = "ProxyManagerActivity"
        private const val EXTRA_USER_ID = "extra_user_id"
        private const val EXTRA_PACKAGE_NAME = "extra_package_name"
        private const val EXTRA_APP_NAME = "extra_app_name"
        private const val DEFAULT_MIHOMO_URL = "http://127.0.0.1:9090"
        private const val DEFAULT_DELAY_TEST_URL = "http://www.gstatic.com/generate_204"
        private const val DEFAULT_DELAY_TIMEOUT_MS = 5000
        private const val MAX_IMPORT_FILE_BYTES = 10 * 1024 * 1024
        private const val MENU_TEST_ALL = 1001
        private const val MENU_CLEAR_ALL = 1002

        fun startForApp(context: Context, userId: Int, packageName: String, appName: String) {
            val intent = Intent(context, ProxyManagerActivity::class.java).apply {
                putExtra(EXTRA_USER_ID, userId)
                putExtra(EXTRA_PACKAGE_NAME, packageName)
                putExtra(EXTRA_APP_NAME, appName)
            }
            context.startActivity(intent)
        }

        fun startGlobal(context: Context) {
            val intent = Intent(context, ProxyManagerActivity::class.java)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(viewBinding.root)

        targetUserId = intent.getIntExtra(EXTRA_USER_ID, -1)
        targetPackageName = intent.getStringExtra(EXTRA_PACKAGE_NAME)
        targetAppName = intent.getStringExtra(EXTRA_APP_NAME)

        val titleRes = if (isAppBindMode) R.string.app_proxy else R.string.proxy_manager_title
        initToolbar(viewBinding.toolbarLayout.toolbar, titleRes, true)
        supportActionBar?.setTitle(titleRes)

        setupAppBindingHeader()
        setupActionButtons()
        setupNodeList()
        loadData(showSpinner = true)
    }

    override fun onDestroy() {
        batchTestToken++
        batchTestJob?.cancel()
        batchTestJob = null
        dismissActiveDialog()
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_TEST_ALL, 0, R.string.proxy_test_all)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        menu.add(Menu.NONE, MENU_CLEAR_ALL, 1, R.string.proxy_clear_all)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            MENU_TEST_ALL -> {
                testAllNodes()
                true
            }
            MENU_CLEAR_ALL -> {
                confirmClearAllNodes()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun setupAppBindingHeader() {
        if (!isAppBindMode) {
            viewBinding.cardAppBinding.visibility = View.GONE
            viewBinding.tvNodesHint.setText(R.string.proxy_nodes_hint_global)
            return
        }

        val pkg = targetPackageName.orEmpty()
        val displayAppName = targetAppName?.takeIf { it.isNotBlank() } ?: pkg

        viewBinding.cardAppBinding.visibility = View.VISIBLE
        viewBinding.tvTargetTitle.text = getString(R.string.proxy_target_title_format, targetUserId, displayAppName)
        viewBinding.tvTargetPackage.text = pkg
        viewBinding.tvNodesHint.setText(R.string.proxy_nodes_hint_bind)

        viewBinding.switchEnableProxy.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            if (isChecked) {
                val candidateNodeId = boundNodeId.takeIf { id ->
                    id.isNotBlank() && nodes.any { it.id == id }
                }
                if (candidateNodeId.isNullOrBlank()) {
                    suppressSwitchCallbacks = true
                    viewBinding.switchEnableProxy.isChecked = false
                    suppressSwitchCallbacks = false
                    toast(R.string.proxy_select_node_first)
                    return@setOnCheckedChangeListener
                }
                saveAppProxyConfig(
                    enabled = true,
                    nodeId = candidateNodeId,
                    routeSpaceGms = currentRouteSpaceGms,
                    successMessage = getString(R.string.proxy_toggle_enabled_saved)
                )
            } else {
                saveAppProxyConfig(
                    enabled = false,
                    nodeId = boundNodeId,
                    routeSpaceGms = currentRouteSpaceGms,
                    successMessage = getString(R.string.proxy_toggle_disabled_saved)
                )
            }
        }

        viewBinding.switchRouteGms.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            currentRouteSpaceGms = isChecked
            if (isProxyEnabled && boundNodeId.isNotBlank()) {
                saveAppProxyConfig(
                    enabled = true,
                    nodeId = boundNodeId,
                    routeSpaceGms = isChecked,
                    successMessage = getString(R.string.proxy_gms_follow_saved)
                )
            }
        }

        viewBinding.btnUnbindDirect.setOnClickListener {
            saveAppProxyConfig(
                enabled = false,
                nodeId = "",
                routeSpaceGms = currentRouteSpaceGms,
                successMessage = getString(R.string.proxy_bind_direct_saved)
            )
        }
    }

    private fun setupActionButtons() {
        viewBinding.btnConnectMihomo.setOnClickListener { showConnectMihomoDialog() }
        viewBinding.btnImportClipboard.setOnClickListener { showClipboardImportDialog() }
        viewBinding.btnImportSubscription.setOnClickListener { showSubscriptionOrFileDialog() }
        viewBinding.btnAddManual.setOnClickListener { showManualEndpointDialog(null) }
    }

    private fun setupNodeList() {
        nodeAdapter = ProxyNodeAdapter()
        viewBinding.rvNodes.layoutManager = LinearLayoutManager(this)
        viewBinding.rvNodes.adapter = nodeAdapter
        viewBinding.rvNodes.itemAnimator = null
    }

    private fun loadData(showSpinner: Boolean = false) {
        lifecycleScope.launch {
            if (showSpinner) showLoading()
            try {
                val (loadedNodes, loadedConfig) = withContext(Dispatchers.IO) {
                    val list = try {
                        BProxyManager.get().getAllNodes().orEmpty()
                    } catch (t: Throwable) {
                        Log.e(TAG, "getAllNodes failed: ${t.message}", t)
                        emptyList()
                    }
                    val cfg: AppProxyConfig? = if (isAppBindMode) {
                        try {
                            BProxyManager.get().getAppProxyConfig(targetPackageName.orEmpty(), targetUserId)
                        } catch (t: Throwable) {
                            Log.e(TAG, "getAppProxyConfig failed: ${t.message}", t)
                            null
                        }
                    } else {
                        null
                    }
                    list to cfg
                }

                if (isFinishing || isDestroyed) return@launch

                nodes.clear()
                nodes.addAll(loadedNodes)
                val validIds = nodes.mapNotNull { it.id }.toSet()
                failedNodeIds.retainAll(validIds)
                testingNodeIds.retainAll(validIds)

                if (isAppBindMode) {
                    applyLoadedAppConfig(loadedConfig)
                }

                renderNodeList()
            } finally {
                if (showSpinner) hideLoading()
            }
        }
    }

    private fun applyLoadedAppConfig(cfg: AppProxyConfig?) {
        if (cfg != null) {
            isProxyEnabled = cfg.enabled
            boundNodeId = cfg.nodeId.orEmpty()
            currentDisplayLabel = cfg.displayLabel.orEmpty()
            currentRouteSpaceGms = cfg.routeSpaceGms
        } else {
            isProxyEnabled = false
            boundNodeId = ""
            currentDisplayLabel = ""
            currentRouteSpaceGms = true
        }
        renderAppBindingState()
    }

    private fun renderAppBindingState() {
        if (!isAppBindMode) return

        suppressSwitchCallbacks = true
        viewBinding.switchEnableProxy.isChecked = isProxyEnabled
        viewBinding.switchRouteGms.isChecked = currentRouteSpaceGms
        suppressSwitchCallbacks = false

        val matchedNode = boundNodeId.takeIf { it.isNotBlank() }?.let { id ->
            nodes.firstOrNull { it.id == id }
        }
        val statusText = when {
            isProxyEnabled && matchedNode != null -> {
                val label = currentDisplayLabel.takeIf { it.isNotBlank() }
                    ?: formatShortNodeSummary(matchedNode)
                getString(R.string.proxy_status_bound, label)
            }
            isProxyEnabled && currentDisplayLabel.isNotBlank() -> {
                getString(R.string.proxy_status_bound, currentDisplayLabel)
            }
            isProxyEnabled -> {
                getString(R.string.proxy_status_node_missing)
            }
            else -> {
                getString(R.string.proxy_status_direct)
            }
        }

        viewBinding.tvBindingStatus.text = statusText
        viewBinding.tvBindingStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (isProxyEnabled) R.color.subtitle_accent else R.color.secondary_text
            )
        )

        val canUnbind = isProxyEnabled || boundNodeId.isNotBlank()
        viewBinding.btnUnbindDirect.isEnabled = canUnbind
        viewBinding.btnUnbindDirect.alpha = if (canUnbind) 1f else 0.45f
    }

    private fun renderNodeList() {
        viewBinding.tvNodesHeader.text = getString(R.string.proxy_nodes_section, nodes.size)
        if (nodes.isEmpty()) {
            viewBinding.rvNodes.visibility = View.GONE
            viewBinding.layoutEmptyNodes.visibility = View.VISIBLE
        } else {
            viewBinding.rvNodes.visibility = View.VISIBLE
            viewBinding.layoutEmptyNodes.visibility = View.GONE
        }
        nodeAdapter.notifyDataSetChanged()
        renderAppBindingState()
    }

    private fun saveAppProxyConfig(
        enabled: Boolean,
        nodeId: String,
        routeSpaceGms: Boolean,
        successMessage: String
    ) {
        val pkg = targetPackageName ?: return
        val selectedNodeSnapshot = if (enabled && nodeId.isNotBlank()) {
            nodes.firstOrNull { it.id == nodeId }
        } else {
            null
        }
        lifecycleScope.launch {
            showLoading()
            val (ok, refreshedCfg, multiPortConflict) = try {
                withContext(Dispatchers.IO) {
                    val saved = try {
                        BProxyManager.get().setAppProxyConfig(pkg, targetUserId, enabled, nodeId, routeSpaceGms)
                    } catch (t: Throwable) {
                        Log.e(TAG, "setAppProxyConfig failed: ${t.message}", t)
                        false
                    }
                    val latest = try {
                        BProxyManager.get().getAppProxyConfig(pkg, targetUserId)
                    } catch (_: Throwable) {
                        null
                    }
                    val conflict = if (saved && enabled && selectedNodeSnapshot != null) {
                        detectExternalSelectorMultiPortConflict(selectedNodeSnapshot)
                    } else {
                        false
                    }
                    Triple(saved, latest, conflict)
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            if (ok) {
                if (refreshedCfg != null) {
                    applyLoadedAppConfig(refreshedCfg)
                } else {
                    isProxyEnabled = enabled
                    boundNodeId = nodeId
                    currentRouteSpaceGms = routeSpaceGms
                    currentDisplayLabel = if (enabled) {
                        nodes.firstOrNull { it.id == nodeId }?.let { formatShortNodeSummary(it) }.orEmpty()
                    } else {
                        ""
                    }
                    renderAppBindingState()
                }
                nodeAdapter.notifyDataSetChanged()
                toast(successMessage)
                if (multiPortConflict) {
                    showExternalMultiPortConflictDialog()
                }
            } else {
                if (refreshedCfg != null) {
                    applyLoadedAppConfig(refreshedCfg)
                } else {
                    renderAppBindingState()
                }
                toast(R.string.proxy_save_failed)
            }
        }
    }

    private fun detectExternalSelectorMultiPortConflict(boundNode: ProxyNodeInfo): Boolean {
        if (boundNode.sourceType != ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO ||
            boundNode.selectorGroup.isNullOrBlank()
        ) {
            return false
        }
        return try {
            val portKey = "${boundNode.server.orEmpty()}:${boundNode.port}"
            val myTarget = "${boundNode.selectorGroup.orEmpty()}->${boundNode.externalTargetName.orEmpty()}"
            val nodeMap = BProxyManager.get().getAllNodes().orEmpty().associateBy { it.id.orEmpty() }
            val core = BlackBoxCore.get()
            val users = core.users.orEmpty()
            for (user in users) {
                val apps = core.getInstalledApplications(0, user.id).orEmpty()
                for (app in apps) {
                    val otherPkg = app.packageName ?: continue
                    if (user.id == targetUserId && otherPkg == targetPackageName) continue
                    val otherCfg = BProxyManager.get().getAppProxyConfig(otherPkg, user.id) ?: continue
                    if (!otherCfg.enabled || otherCfg.nodeId.isNullOrBlank()) continue
                    val otherNode = nodeMap[otherCfg.nodeId] ?: continue
                    if (otherNode.sourceType != ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO ||
                        otherNode.selectorGroup.isNullOrBlank()
                    ) {
                        continue
                    }
                    val otherPortKey = "${otherNode.server.orEmpty()}:${otherNode.port}"
                    val otherTarget = "${otherNode.selectorGroup.orEmpty()}->${otherNode.externalTargetName.orEmpty()}"
                    if (otherPortKey == portKey && otherTarget != myTarget) {
                        return true
                    }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun showExternalMultiPortConflictDialog() {
        val alert = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.proxy_mihomo_multi_port_title)
            .setMessage(R.string.proxy_mihomo_multi_port_conflict_advice)
            .setPositiveButton(R.string.done, null)
            .setNeutralButton(R.string.proxy_mihomo_copy_yaml_btn) { _, _ ->
                copyExternalMihomoListenersYaml()
            }
            .create()
        showDialogTracked(alert)
    }

    private fun handleNodeClick(node: ProxyNodeInfo) {
        if (isAppBindMode) {
            val nodeId = node.id.orEmpty()
            if (nodeId.isBlank()) return
            val label = formatDisplayName(node)
            saveAppProxyConfig(
                enabled = true,
                nodeId = nodeId,
                routeSpaceGms = currentRouteSpaceGms,
                successMessage = getString(R.string.proxy_bind_saved, label)
            )
        } else {
            showNodeDetailDialog(node)
        }
    }

    private fun showNodeDetailDialog(node: ProxyNodeInfo) {
        val lines = mutableListOf<String>()
        lines.add(getString(R.string.proxy_node_detail_source, formatSourceLabel(node.sourceType)))
        lines.add(getString(R.string.proxy_node_detail_protocol, formatProtocolLabel(node)))
        val endpoint = formatEndpoint(node)
        if (endpoint.isNotBlank()) {
            lines.add(getString(R.string.proxy_node_detail_endpoint, endpoint))
        }
        val group = node.selectorGroup.orEmpty().trim()
        if (group.isNotBlank()) {
            lines.add(getString(R.string.proxy_node_detail_group, group))
        }
        val tag = node.sourceTag.orEmpty().trim()
        if (tag.isNotBlank()) {
            lines.add(getString(R.string.proxy_node_detail_tag, tag))
        }
        val delayText = when {
            node.lastDelayMs > 0 -> getString(R.string.proxy_delay_ms, node.lastDelayMs)
            node.id.orEmpty() in failedNodeIds -> getString(R.string.proxy_delay_timeout)
            else -> getString(R.string.proxy_delay_untested)
        }
        lines.add(getString(R.string.proxy_node_detail_delay, delayText))

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(formatDisplayName(node))
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.proxy_test_single) { _, _ ->
                testSingleNode(node)
            }
            .setNegativeButton(R.string.proxy_close, null)

        if (node.sourceType == ProxyNodeInfo.SOURCE_MANUAL_ENDPOINT) {
            builder.setNeutralButton(R.string.proxy_manual_edit_btn) { _, _ ->
                showManualEndpointDialog(node)
            }
        }
        showDialogTracked(builder.create())
    }

    // ------------------------------------------------------------------------
    // 1) Connect External Mihomo API
    // ------------------------------------------------------------------------

    private fun showConnectMihomoDialog() {
        lifecycleScope.launch {
            showLoading()
            val (savedUrl, savedSecret) = try {
                withContext(Dispatchers.IO) {
                    try {
                        val raw = BProxyManager.get().getSavedMihomoControllerConfig().orEmpty()
                        if (raw.isNotBlank()) {
                            val json = JSONObject(raw)
                            val url = json.optString("url", DEFAULT_MIHOMO_URL).ifBlank { DEFAULT_MIHOMO_URL }
                            val secret = json.optString("secret", "")
                            url to secret
                        } else {
                            DEFAULT_MIHOMO_URL to ""
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "getSavedMihomoControllerConfig failed: ${t.message}")
                        DEFAULT_MIHOMO_URL to ""
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            val container = buildDialogContainer()
            container.addView(buildDialogHintText(getString(R.string.proxy_mihomo_dialog_desc)))

            val urlInput = buildStyledEditText(
                hint = getString(R.string.proxy_mihomo_url_hint),
                prefill = savedUrl,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            )
            container.addView(urlInput, dialogFieldParams(topDp = 12))

            val secretInput = buildStyledEditText(
                hint = getString(R.string.proxy_mihomo_secret_hint),
                prefill = savedSecret,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )
            container.addView(secretInput, dialogFieldParams(topDp = 10))

            val copyYamlBtn = buildSecondaryActionButton(getString(R.string.proxy_mihomo_copy_yaml_btn))
            copyYamlBtn.setOnClickListener { copyExternalMihomoListenersYaml() }
            container.addView(copyYamlBtn, dialogFieldParams(topDp = 12))

            val dialog = MaterialAlertDialogBuilder(this@ProxyManagerActivity)
                .setTitle(R.string.proxy_mihomo_dialog_title)
                .setView(wrapInScrollView(container))
                .setPositiveButton(R.string.proxy_mihomo_sync_btn, null)
                .setNegativeButton(R.string.cancel, null)
                .create()

            showDialogTracked(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val url = urlInput.text?.toString()?.trim().orEmpty()
                val secret = secretInput.text?.toString()?.trim().orEmpty()
                if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                    toast(R.string.proxy_mihomo_invalid_url)
                    return@setOnClickListener
                }
                dialog.dismiss()
                performSyncExternalMihomo(url, secret)
            }
        }
    }

    private fun performSyncExternalMihomo(controllerUrl: String, secret: String) {
        lifecycleScope.launch {
            showLoading()
            val rawResult = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().syncNodesFromExternalMihomo(controllerUrl, secret)
                    } catch (t: Throwable) {
                        Log.e(TAG, "syncNodesFromExternalMihomo failed: ${t.message}", t)
                        null
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            if (rawResult == null) {
                toast(R.string.proxy_service_unavailable)
                return@launch
            }

            val parsed = parseServiceJson(rawResult)
            if (parsed.ok) {
                loadData(showSpinner = false)
                val summary = if (parsed.inboundPort > 0) {
                    getString(R.string.proxy_mihomo_sync_success, parsed.added, parsed.inboundPort)
                } else {
                    parsed.message.ifBlank { getString(R.string.proxy_import_success, parsed.added) }
                }
                val hasTunWarning = parsed.tunWarning.isNotBlank()
                if (hasTunWarning || parsed.multiPortConflict) {
                    val sections = mutableListOf<String>()
                    sections.add(summary)
                    if (hasTunWarning) {
                        sections.add(localizeTunWarning(parsed.tunWarning))
                        sections.add(getString(R.string.proxy_mihomo_tun_warning_advice))
                    }
                    if (parsed.multiPortConflict) {
                        sections.add(getString(R.string.proxy_mihomo_multi_port_conflict_advice))
                    }
                    val dialogTitleRes = if (hasTunWarning) {
                        R.string.proxy_mihomo_tun_warning_title
                    } else {
                        R.string.proxy_mihomo_multi_port_title
                    }
                    val alert = MaterialAlertDialogBuilder(this@ProxyManagerActivity)
                        .setTitle(dialogTitleRes)
                        .setMessage(sections.joinToString("\n\n"))
                        .setPositiveButton(R.string.done, null)
                        .setNeutralButton(R.string.proxy_mihomo_copy_yaml_btn) { _, _ ->
                            copyExternalMihomoListenersYaml()
                        }
                        .create()
                    showDialogTracked(alert)
                } else {
                    toast(summary)
                }
            } else {
                val reason = parsed.message.ifBlank { rawResult }
                toast(getString(R.string.proxy_mihomo_sync_failed, reason))
            }
        }
    }

    private fun copyExternalMihomoListenersYaml() {
        lifecycleScope.launch {
            showLoading()
            val yaml = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().generateExternalMihomoListenersYaml().orEmpty()
                    } catch (t: Throwable) {
                        Log.e(TAG, "generateExternalMihomoListenersYaml failed: ${t.message}", t)
                        ""
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            if (yaml.isBlank()) {
                toast(R.string.proxy_mihomo_yaml_empty)
                return@launch
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Mihomo Listeners YAML", yaml))
            toast(R.string.proxy_mihomo_yaml_copied)
        }
    }

    // ------------------------------------------------------------------------
    // 2) Clipboard / Link / YAML Text Import
    // ------------------------------------------------------------------------

    private fun showClipboardImportDialog() {
        val container = buildDialogContainer()
        container.addView(buildDialogHintText(getString(R.string.proxy_clipboard_dialog_desc)))

        val readClipBtn = buildSecondaryActionButton(getString(R.string.proxy_clipboard_read_btn))
        container.addView(readClipBtn, dialogFieldParams(topDp = 10))

        val contentInput = buildStyledEditText(
            hint = getString(R.string.proxy_clipboard_input_hint),
            prefill = "",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply {
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
        }
        container.addView(contentInput, dialogFieldParams(topDp = 10))

        val tagInput = buildStyledEditText(
            hint = getString(R.string.proxy_clipboard_tag_hint),
            prefill = "",
            inputType = InputType.TYPE_CLASS_TEXT
        )
        container.addView(tagInput, dialogFieldParams(topDp = 10))

        readClipBtn.setOnClickListener {
            val clipText = readClipboardText()
            if (clipText.isBlank()) {
                toast(R.string.proxy_clipboard_empty)
            } else {
                contentInput.setText(clipText)
                contentInput.setSelection(clipText.length)
                toast(R.string.proxy_clipboard_pasted)
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.proxy_clipboard_dialog_title)
            .setView(wrapInScrollView(container))
            .setPositiveButton(R.string.proxy_import_btn, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        showDialogTracked(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val rawText = contentInput.text?.toString()?.trim().orEmpty()
            if (rawText.isBlank()) {
                toast(R.string.proxy_import_empty_input)
                return@setOnClickListener
            }
            val sourceTag = tagInput.text?.toString()?.trim().orEmpty()
                .ifBlank { getString(R.string.proxy_clipboard_default_tag) }
            dialog.dismiss()
            performImportFromText(rawText, sourceTag)
        }
    }

    private fun readClipboardText(): String {
        return try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = clipboard?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            } else {
                ""
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read clipboard: ${t.message}")
            ""
        }
    }

    private fun performImportFromText(rawText: String, sourceTag: String) {
        lifecycleScope.launch {
            showLoading()
            val rawResult = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().importNodesFromText(rawText, sourceTag)
                    } catch (t: Throwable) {
                        Log.e(TAG, "importNodesFromText failed: ${t.message}", t)
                        null
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch
            handleImportResult(rawResult)
        }
    }

    // ------------------------------------------------------------------------
    // 3) Subscription URL / Local YAML File (via OpenDocument, zero permissions)
    // ------------------------------------------------------------------------

    private fun showSubscriptionOrFileDialog() {
        val container = buildDialogContainer()
        container.addView(buildDialogHintText(getString(R.string.proxy_sub_dialog_desc)))

        val urlInput = buildStyledEditText(
            hint = getString(R.string.proxy_sub_url_hint),
            prefill = "",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        container.addView(urlInput, dialogFieldParams(topDp = 12))

        val pickFileBtn = buildSecondaryActionButton(getString(R.string.proxy_sub_pick_file_btn))
        container.addView(pickFileBtn, dialogFieldParams(topDp = 12))

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.proxy_sub_dialog_title)
            .setView(wrapInScrollView(container))
            .setPositiveButton(R.string.proxy_sub_import_btn, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        pickFileBtn.setOnClickListener {
            dialog.dismiss()
            try {
                openYamlDocumentLauncher.launch(arrayOf("*/*"))
            } catch (t: Throwable) {
                Log.e(TAG, "OpenDocument launch failed: ${t.message}", t)
                toast(getString(R.string.proxy_error_generic, t.message.orEmpty()))
            }
        }

        showDialogTracked(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val url = urlInput.text?.toString()?.trim().orEmpty()
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                toast(R.string.proxy_sub_invalid_url)
                return@setOnClickListener
            }
            dialog.dismiss()
            performImportFromSubscriptionUrl(url)
        }
    }

    private fun performImportFromSubscriptionUrl(subUrl: String) {
        lifecycleScope.launch {
            showLoading()
            val rawResult = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().importNodesFromSubscriptionUrl(subUrl)
                    } catch (t: Throwable) {
                        Log.e(TAG, "importNodesFromSubscriptionUrl failed: ${t.message}", t)
                        null
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch
            handleImportResult(rawResult)
        }
    }

    private fun importNodesFromDocumentUri(uri: Uri) {
        lifecycleScope.launch {
            showLoading()
            val outcome = try {
                withContext(Dispatchers.IO) {
                    readDocumentAndImport(uri)
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            when (outcome) {
                is DocumentImportOutcome.TooLarge -> toast(R.string.proxy_file_too_large)
                is DocumentImportOutcome.Empty -> toast(R.string.proxy_file_empty)
                is DocumentImportOutcome.Error -> toast(getString(R.string.proxy_import_failed, outcome.message))
                is DocumentImportOutcome.ServiceResult -> handleImportResult(outcome.rawJson)
            }
        }
    }

    private sealed class DocumentImportOutcome {
        object TooLarge : DocumentImportOutcome()
        object Empty : DocumentImportOutcome()
        data class Error(val message: String) : DocumentImportOutcome()
        data class ServiceResult(val rawJson: String?) : DocumentImportOutcome()
    }

    private fun readDocumentAndImport(uri: Uri): DocumentImportOutcome {
        var tmpFile: File? = null
        return try {
            val displayName = resolveDocumentDisplayName(uri)
            val candidate = File(cacheDir, "proxy_import_${UUID.randomUUID()}.tmp")
            tmpFile = candidate
            var total = 0L
            var hasNonWhitespace = false
            val opened = contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(candidate).use { output ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_IMPORT_FILE_BYTES) {
                            return DocumentImportOutcome.TooLarge
                        }
                        if (!hasNonWhitespace) {
                            for (i in 0 until read) {
                                val b = buf[i].toInt() and 0xFF
                                if (b != ' '.code && b != '\t'.code && b != '\n'.code && b != '\r'.code) {
                                    hasNonWhitespace = true
                                    break
                                }
                            }
                        }
                        output.write(buf, 0, read)
                    }
                }
                true
            } ?: false

            if (!opened || total == 0L || !hasNonWhitespace) {
                DocumentImportOutcome.Empty
            } else {
                val res = BProxyManager.get().importNodesFromFile(candidate.absolutePath, displayName)
                DocumentImportOutcome.ServiceResult(res)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed reading selected document: ${t.message}", t)
            DocumentImportOutcome.Error(t.message ?: "IO error")
        } finally {
            try {
                if (tmpFile != null && tmpFile.exists()) {
                    tmpFile.delete()
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveDocumentDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "local-config"
    }

    private fun handleImportResult(rawResult: String?) {
        if (rawResult == null) {
            toast(R.string.proxy_service_unavailable)
            return
        }
        val parsed = parseServiceJson(rawResult)
        if (parsed.ok) {
            loadData(showSpinner = false)
            val msg = parsed.message.ifBlank { getString(R.string.proxy_import_success, parsed.added) }
            toast(msg)
        } else {
            val err = parsed.message.ifBlank { rawResult }
            toast(getString(R.string.proxy_import_failed, err))
        }
    }

    // ------------------------------------------------------------------------
    // 4) Local Port / Manual SOCKS5 · HTTP Endpoint + One-Click Port Scan
    // ------------------------------------------------------------------------

    private fun showManualEndpointDialog(existing: ProxyNodeInfo?) {
        val container = buildDialogContainer()

        val scanBtn = buildSecondaryActionButton(getString(R.string.proxy_manual_scan_btn))
        container.addView(scanBtn, dialogFieldParams(topDp = 0))

        val scanStatusView = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@ProxyManagerActivity, R.color.secondary_text))
            textSize = 12f
            visibility = View.GONE
        }
        container.addView(scanStatusView, dialogFieldParams(topDp = 8))

        val portsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val portsScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(portsRow)
        }
        container.addView(portsScroller, dialogFieldParams(topDp = 6))

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        val primaryColor = ContextCompat.getColor(this, R.color.primary)
        val textColor = ContextCompat.getColor(this, R.color.primary_text)
        val rbSocks5 = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.proxy_manual_type_socks5)
            setTextColor(textColor)
            buttonTintList = ColorStateList.valueOf(primaryColor)
        }
        val rbHttp = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.proxy_manual_type_http)
            setTextColor(textColor)
            buttonTintList = ColorStateList.valueOf(primaryColor)
            setPadding(dp(16), 0, 0, 0)
        }
        radioGroup.addView(rbSocks5)
        radioGroup.addView(rbHttp)
        val initialIsHttp = existing != null && (
            existing.localProxyType == ProxyNodeInfo.PROXY_TYPE_HTTP ||
                existing.protocol.orEmpty().equals("HTTP", ignoreCase = true)
            )
        radioGroup.check(if (initialIsHttp) rbHttp.id else rbSocks5.id)
        container.addView(radioGroup, dialogFieldParams(topDp = 10))

        val nameInput = buildStyledEditText(
            hint = getString(R.string.proxy_manual_name_hint),
            prefill = existing?.name.orEmpty(),
            inputType = InputType.TYPE_CLASS_TEXT
        )
        container.addView(nameInput, dialogFieldParams(topDp = 8))

        val hostInput = buildStyledEditText(
            hint = getString(R.string.proxy_manual_host_hint),
            prefill = existing?.server?.takeIf { it.isNotBlank() } ?: "127.0.0.1",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        container.addView(hostInput, dialogFieldParams(topDp = 8))

        val portInput = buildStyledEditText(
            hint = getString(R.string.proxy_manual_port_hint),
            prefill = existing?.port?.takeIf { it > 0 }?.toString().orEmpty(),
            inputType = InputType.TYPE_CLASS_NUMBER
        )
        container.addView(portInput, dialogFieldParams(topDp = 8))

        val userInput = buildStyledEditText(
            hint = getString(R.string.proxy_manual_user_hint),
            prefill = existing?.authUser.orEmpty(),
            inputType = InputType.TYPE_CLASS_TEXT
        )
        container.addView(userInput, dialogFieldParams(topDp = 8))

        val passInput = buildStyledEditText(
            hint = getString(R.string.proxy_manual_pass_hint),
            prefill = existing?.authPass.orEmpty(),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        container.addView(passInput, dialogFieldParams(topDp = 8))

        scanBtn.setOnClickListener {
            scanBtn.isEnabled = false
            scanStatusView.visibility = View.VISIBLE
            scanStatusView.text = getString(R.string.proxy_manual_scanning)
            portsScroller.visibility = View.GONE
            portsRow.removeAllViews()

            lifecycleScope.launch {
                val scannedPorts = withContext(Dispatchers.IO) {
                    parseScannedPorts(
                        try {
                            BProxyManager.get().scanLocalProxyPorts()
                        } catch (t: Throwable) {
                            Log.e(TAG, "scanLocalProxyPorts failed: ${t.message}", t)
                            null
                        }
                    )
                }
                if (isFinishing || isDestroyed) return@launch
                scanBtn.isEnabled = true

                if (scannedPorts.isEmpty()) {
                    scanStatusView.text = getString(R.string.proxy_manual_scan_none)
                    portsScroller.visibility = View.GONE
                } else {
                    scanStatusView.text = getString(R.string.proxy_manual_scan_found)
                    portsRow.removeAllViews()
                    for (port in scannedPorts) {
                        val chip = TextView(this@ProxyManagerActivity).apply {
                            text = ":$port"
                            textSize = 12f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@ProxyManagerActivity, R.color.subtitle_accent))
                            background = createPillDrawable(
                                fillColor = Color.parseColor("#242B42"),
                                strokeColor = Color.parseColor("#7C6EFF"),
                                cornerDp = 12
                            )
                            setPadding(dp(12), dp(6), dp(12), dp(6))
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                hostInput.setText("127.0.0.1")
                                portInput.setText(port.toString())
                                if (nameInput.text.isNullOrBlank()) {
                                    nameInput.setText("Local :$port")
                                }
                            }
                        }
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            marginEnd = dp(8)
                        }
                        portsRow.addView(chip, lp)
                    }
                    portsScroller.visibility = View.VISIBLE
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.proxy_manual_dialog_title)
            .setView(wrapInScrollView(container))
            .setPositiveButton(R.string.proxy_manual_save_btn, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        showDialogTracked(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val host = hostInput.text?.toString()?.trim().orEmpty()
            val port = portInput.text?.toString()?.trim()?.toIntOrNull() ?: -1
            if (host.isBlank()) {
                toast(R.string.proxy_manual_invalid_host)
                return@setOnClickListener
            }
            if (port !in 1..65535) {
                toast(R.string.proxy_manual_invalid_port)
                return@setOnClickListener
            }
            val proxyType = if (radioGroup.checkedRadioButtonId == rbHttp.id) {
                ProxyNodeInfo.PROXY_TYPE_HTTP
            } else {
                ProxyNodeInfo.PROXY_TYPE_SOCKS5
            }
            val protoText = if (proxyType == ProxyNodeInfo.PROXY_TYPE_HTTP) "HTTP" else "SOCKS5"
            val name = nameInput.text?.toString()?.trim().orEmpty().ifBlank { "$protoText $host:$port" }
            val username = userInput.text?.toString()?.trim().orEmpty()
            val password = passInput.text?.toString().orEmpty()
            val existingId = existing?.id.orEmpty()

            dialog.dismiss()
            performSaveManualEndpoint(existingId, name, proxyType, host, port, username, password)
        }
    }

    private fun performSaveManualEndpoint(
        existingId: String,
        name: String,
        proxyType: Int,
        host: String,
        port: Int,
        username: String,
        password: String
    ) {
        lifecycleScope.launch {
            showLoading()
            val saved = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().saveManualEndpointNode(
                            existingId,
                            name,
                            proxyType,
                            host,
                            port,
                            username,
                            password
                        )
                    } catch (t: Throwable) {
                        Log.e(TAG, "saveManualEndpointNode failed: ${t.message}", t)
                        null
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            if (saved != null) {
                loadData(showSpinner = false)
                toast(getString(R.string.proxy_manual_saved, formatDisplayName(saved)))
            } else {
                toast(R.string.proxy_save_failed)
            }
        }
    }

    // ------------------------------------------------------------------------
    // Latency Testing & Node Deletion / Clear All
    // ------------------------------------------------------------------------

    private fun testSingleNode(node: ProxyNodeInfo) {
        val nodeId = node.id.orEmpty()
        if (nodeId.isBlank() || nodeId in testingNodeIds) return

        testingNodeIds.add(nodeId)
        failedNodeIds.remove(nodeId)
        notifyNodeChanged(nodeId)

        lifecycleScope.launch {
            val delayMs = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().testNodeDelay(nodeId, DEFAULT_DELAY_TEST_URL, DEFAULT_DELAY_TIMEOUT_MS)
                    } catch (t: Throwable) {
                        Log.w(TAG, "testNodeDelay failed for $nodeId: ${t.message}")
                        -1
                    }
                }
            } catch (e: CancellationException) {
                testingNodeIds.remove(nodeId)
                throw e
            }

            if (isFinishing || isDestroyed) return@launch

            testingNodeIds.remove(nodeId)
            applyNodeDelayResult(nodeId, delayMs)
        }
    }

    private fun testAllNodes() {
        val snapshot = nodes.filter { !it.id.isNullOrBlank() }
        if (snapshot.isEmpty()) {
            toast(R.string.proxy_test_all_empty)
            return
        }

        val runToken = ++batchTestToken
        batchTestJob?.cancel()
        val ids = snapshot.map { it.id.orEmpty() }
        testingNodeIds.addAll(ids)
        failedNodeIds.removeAll(ids.toSet())
        nodeAdapter.notifyDataSetChanged()

        batchTestJob = lifecycleScope.launch {
            var reachableCount = 0
            try {
                for (chunk in snapshot.chunked(5)) {
                    val results = coroutineScope {
                        chunk.map { node ->
                            val nodeId = node.id.orEmpty()
                            async(Dispatchers.IO) {
                                val delayMs = try {
                                    BProxyManager.get().testNodeDelay(
                                        nodeId,
                                        DEFAULT_DELAY_TEST_URL,
                                        DEFAULT_DELAY_TIMEOUT_MS
                                    )
                                } catch (t: Throwable) {
                                    Log.w(TAG, "Batch testNodeDelay failed for $nodeId: ${t.message}")
                                    -1
                                }
                                nodeId to delayMs
                            }
                        }.awaitAll()
                    }
                    if (isFinishing || isDestroyed || batchTestToken != runToken) return@launch
                    for ((nodeId, delayMs) in results) {
                        testingNodeIds.remove(nodeId)
                        if (delayMs > 0) reachableCount++
                        applyNodeDelayResult(nodeId, delayMs)
                    }
                }
                if (!isFinishing && !isDestroyed && batchTestToken == runToken) {
                    toast(getString(R.string.proxy_test_all_done, reachableCount, snapshot.size))
                }
            } finally {
                if (batchTestToken == runToken) {
                    batchTestJob = null
                    testingNodeIds.removeAll(ids.toSet())
                    if (!isFinishing && !isDestroyed) {
                        nodeAdapter.notifyDataSetChanged()
                    }
                }
            }
        }
    }

    private fun applyNodeDelayResult(nodeId: String, delayMs: Int) {
        val index = nodes.indexOfFirst { it.id == nodeId }
        if (index >= 0) {
            nodes[index].lastDelayMs = delayMs
        }
        if (delayMs > 0) {
            failedNodeIds.remove(nodeId)
        } else {
            failedNodeIds.add(nodeId)
        }
        if (index >= 0) {
            nodeAdapter.notifyItemChanged(index)
        }
    }

    private fun notifyNodeChanged(nodeId: String) {
        val index = nodes.indexOfFirst { it.id == nodeId }
        if (index >= 0) {
            nodeAdapter.notifyItemChanged(index)
        }
    }

    private fun confirmDeleteNode(node: ProxyNodeInfo) {
        val nodeId = node.id.orEmpty()
        if (nodeId.isBlank()) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.proxy_delete)
            .setMessage(getString(R.string.proxy_delete_confirm, formatDisplayName(node)))
            .setPositiveButton(R.string.proxy_delete) { _, _ ->
                performDeleteNode(nodeId)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        showDialogTracked(dialog)
    }

    private fun performDeleteNode(nodeId: String) {
        lifecycleScope.launch {
            showLoading()
            val deleted = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().deleteNode(nodeId)
                    } catch (t: Throwable) {
                        Log.e(TAG, "deleteNode failed: ${t.message}", t)
                        false
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            if (deleted) {
                testingNodeIds.remove(nodeId)
                failedNodeIds.remove(nodeId)
                toast(R.string.proxy_deleted)
                loadData(showSpinner = false)
            } else {
                toast(R.string.proxy_save_failed)
            }
        }
    }

    private fun confirmClearAllNodes() {
        if (nodes.isEmpty()) {
            toast(R.string.proxy_empty_title)
            return
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.proxy_clear_all)
            .setMessage(getString(R.string.proxy_clear_all_confirm, nodes.size))
            .setPositiveButton(R.string.proxy_clear_all) { _, _ ->
                performClearAllNodes()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        showDialogTracked(dialog)
    }

    private fun performClearAllNodes() {
        batchTestToken++
        batchTestJob?.cancel()
        batchTestJob = null
        lifecycleScope.launch {
            showLoading()
            val cleared = try {
                withContext(Dispatchers.IO) {
                    try {
                        BProxyManager.get().clearAllNodes()
                    } catch (t: Throwable) {
                        Log.e(TAG, "clearAllNodes failed: ${t.message}", t)
                        -1
                    }
                }
            } finally {
                hideLoading()
            }

            if (isFinishing || isDestroyed) return@launch

            if (cleared >= 0) {
                testingNodeIds.clear()
                failedNodeIds.clear()
                toast(getString(R.string.proxy_cleared_count, cleared))
                loadData(showSpinner = false)
            } else {
                toast(R.string.proxy_service_unavailable)
            }
        }
    }

    // ------------------------------------------------------------------------
    // JSON & Formatting Helpers
    // ------------------------------------------------------------------------

    private data class ServiceActionJson(
        val ok: Boolean,
        val added: Int,
        val inboundPort: Int,
        val tunWarning: String,
        val multiPortConflict: Boolean,
        val message: String
    )

    private fun parseServiceJson(raw: String): ServiceActionJson {
        return try {
            val obj = JSONObject(raw)
            ServiceActionJson(
                ok = obj.optBoolean("ok", false),
                added = obj.optInt("added", 0),
                inboundPort = obj.optInt("inboundPort", 0),
                tunWarning = obj.optString("tunWarning", "").trim(),
                multiPortConflict = obj.optBoolean("multiPortConflict", false),
                message = obj.optString("message", "").trim()
            )
        } catch (_: Throwable) {
            ServiceActionJson(
                ok = false,
                added = 0,
                inboundPort = 0,
                tunWarning = "",
                multiPortConflict = false,
                message = raw.trim()
            )
        }
    }

    private fun localizeTunWarning(rawWarning: String): String {
        val trimmed = rawWarning.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains("TUN mode is enabled", ignoreCase = true) ||
            trimmed.contains("com.local.musespace", ignoreCase = true)
        ) {
            getString(R.string.proxy_mihomo_tun_warning_localized)
        } else {
            trimmed
        }
    }

    private fun parseScannedPorts(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONObject(raw).optJSONArray("ports") ?: return emptyList()
            val result = ArrayList<Int>(arr.length())
            for (i in 0 until arr.length()) {
                val p = arr.optInt(i, -1)
                if (p in 1..65535) result.add(p)
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun formatDisplayName(node: ProxyNodeInfo): String {
        return node.name?.takeIf { it.isNotBlank() }
            ?: node.externalTargetName?.takeIf { it.isNotBlank() }
            ?: formatEndpoint(node).takeIf { it.isNotBlank() }
            ?: node.id.orEmpty()
    }

    private fun formatSourceLabel(sourceType: Int): String {
        return when (sourceType) {
            ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO -> getString(R.string.proxy_source_external_mihomo)
            ProxyNodeInfo.SOURCE_MANUAL_ENDPOINT -> getString(R.string.proxy_source_manual)
            else -> getString(R.string.proxy_source_embedded)
        }
    }

    private fun formatProtocolLabel(node: ProxyNodeInfo): String {
        val proto = node.protocol.orEmpty().trim()
        if (proto.isNotBlank()) return proto.uppercase()
        return when (node.localProxyType) {
            ProxyNodeInfo.PROXY_TYPE_SOCKS5 -> "SOCKS5"
            ProxyNodeInfo.PROXY_TYPE_HTTP -> "HTTP"
            else -> "PROXY"
        }
    }

    private fun formatMetaLine(node: ProxyNodeInfo): String {
        val base = "${formatSourceLabel(node.sourceType)} · ${formatProtocolLabel(node)}"
        val group = node.selectorGroup.orEmpty().trim()
        return if (group.isNotBlank()) "$base · $group" else base
    }

    private fun formatEndpoint(node: ProxyNodeInfo): String {
        val server = node.server.orEmpty().trim()
        if (server.isNotBlank()) {
            return if (node.port > 0) "$server:${node.port}" else server
        }
        val externalTarget = node.externalTargetName.orEmpty().trim()
        if (externalTarget.isNotBlank()) {
            return externalTarget
        }
        return node.sourceTag.orEmpty().trim()
    }

    private fun formatShortNodeSummary(node: ProxyNodeInfo): String {
        return "${formatProtocolLabel(node)} · ${formatDisplayName(node)}"
    }

    // ------------------------------------------------------------------------
    // Dialog View Helpers
    // ------------------------------------------------------------------------

    private fun showDialogTracked(dialog: AlertDialog) {
        dismissActiveDialog()
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
            }
        }
        try {
            dialog.show()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to show dialog: ${t.message}")
        }
    }

    private fun dismissActiveDialog() {
        val dlg = activeDialog ?: return
        activeDialog = null
        try {
            if (dlg.isShowing) dlg.dismiss()
        } catch (_: Throwable) {
        }
    }

    private fun buildDialogContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
    }

    private fun wrapInScrollView(content: View): ScrollView {
        return ScrollView(this).apply {
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun buildDialogHintText(textValue: String): TextView {
        return TextView(this).apply {
            text = textValue
            textSize = 12.5f
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(this@ProxyManagerActivity, R.color.secondary_text))
        }
    }

    private fun buildStyledEditText(hint: String, prefill: String, inputType: Int): EditText {
        return EditText(this).apply {
            this.hint = hint
            setText(prefill)
            this.inputType = inputType
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@ProxyManagerActivity, R.color.primary_text))
            setHintTextColor(ContextCompat.getColor(this@ProxyManagerActivity, R.color.secondary_text))
            background = createPillDrawable(
                fillColor = Color.parseColor("#101420"),
                strokeColor = Color.parseColor("#2E374D"),
                cornerDp = 10
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
    }

    private fun buildSecondaryActionButton(label: String): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@ProxyManagerActivity, R.color.subtitle_accent))
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#242B42"))
            strokeColor = ColorStateList.valueOf(Color.parseColor("#3B4668"))
            strokeWidth = dp(1)
            cornerRadius = dp(10)
            elevation = 0f
            stateListAnimator = null
            minHeight = dp(40)
        }
    }

    private fun dialogFieldParams(topDp: Int): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(topDp)
        }
    }

    private fun createPillDrawable(fillColor: Int, strokeColor: Int, cornerDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(cornerDp).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density + 0.5f).toInt()
    }

    // ------------------------------------------------------------------------
    // RecyclerView Adapter
    // ------------------------------------------------------------------------

    private inner class ProxyNodeAdapter : RecyclerView.Adapter<ProxyNodeAdapter.NodeVH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NodeVH {
            val binding = ItemProxyNodeBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return NodeVH(binding)
        }

        override fun onBindViewHolder(holder: NodeVH, position: Int) {
            holder.bind(nodes[position])
        }

        override fun getItemCount(): Int = nodes.size

        inner class NodeVH(private val binding: ItemProxyNodeBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(node: ProxyNodeInfo) {
                val nodeId = node.id.orEmpty()
                val isSelected = isAppBindMode && isProxyEnabled && nodeId.isNotBlank() && nodeId == boundNodeId

                binding.tvNodeName.text = formatDisplayName(node)
                binding.tvNodeMeta.text = formatMetaLine(node)
                val endpoint = formatEndpoint(node)
                if (endpoint.isNotBlank()) {
                    binding.tvNodeEndpoint.text = endpoint
                    binding.tvNodeEndpoint.visibility = View.VISIBLE
                } else {
                    binding.tvNodeEndpoint.text = ""
                    binding.tvNodeEndpoint.visibility = View.GONE
                }

                if (isSelected) {
                    binding.cardNode.setCardBackgroundColor(Color.parseColor("#1D2236"))
                    binding.cardNode.strokeColor = ContextCompat.getColor(this@ProxyManagerActivity, R.color.primary)
                    binding.cardNode.strokeWidth = dp(2)
                    binding.tvSelectedBadge.visibility = View.VISIBLE
                    binding.tvSelectedBadge.background = createPillDrawable(
                        fillColor = ContextCompat.getColor(this@ProxyManagerActivity, R.color.primary),
                        strokeColor = ContextCompat.getColor(this@ProxyManagerActivity, R.color.primary_light),
                        cornerDp = 10
                    )
                } else {
                    binding.cardNode.setCardBackgroundColor(
                        ContextCompat.getColor(this@ProxyManagerActivity, R.color.bg_card)
                    )
                    binding.cardNode.strokeColor =
                        ContextCompat.getColor(this@ProxyManagerActivity, R.color.card_stroke)
                    binding.cardNode.strokeWidth = dp(1)
                    binding.tvSelectedBadge.visibility = View.GONE
                }

                bindDelayBadge(node, nodeId)

                binding.cardNode.setOnClickListener { handleNodeClick(node) }
                binding.tvDelayBadge.setOnClickListener { testSingleNode(node) }
                binding.btnDeleteNode.setOnClickListener { confirmDeleteNode(node) }
            }

            private fun bindDelayBadge(node: ProxyNodeInfo, nodeId: String) {
                val isTesting = nodeId in testingNodeIds
                val isFailed = nodeId in failedNodeIds
                val delay = node.lastDelayMs

                when {
                    isTesting -> {
                        binding.tvDelayBadge.text = getString(R.string.proxy_testing)
                        binding.tvDelayBadge.setTextColor(
                            ContextCompat.getColor(this@ProxyManagerActivity, R.color.secondary_text)
                        )
                        binding.tvDelayBadge.background = createPillDrawable(
                            fillColor = Color.parseColor("#1E2438"),
                            strokeColor = Color.parseColor("#323B56"),
                            cornerDp = 12
                        )
                    }
                    delay > 0 -> {
                        binding.tvDelayBadge.text = getString(R.string.proxy_delay_ms, delay)
                        val (textColor, fillColor, strokeColor) = when {
                            delay <= 250 -> Triple(
                                Color.parseColor("#34D399"),
                                Color.parseColor("#1F34D399"),
                                Color.parseColor("#4D34D399")
                            )
                            delay <= 600 -> Triple(
                                Color.parseColor("#FBBF24"),
                                Color.parseColor("#1FFBBF24"),
                                Color.parseColor("#4DFBBF24")
                            )
                            else -> Triple(
                                Color.parseColor("#F87171"),
                                Color.parseColor("#1FF87171"),
                                Color.parseColor("#4DF87171")
                            )
                        }
                        binding.tvDelayBadge.setTextColor(textColor)
                        binding.tvDelayBadge.background = createPillDrawable(fillColor, strokeColor, 12)
                    }
                    isFailed -> {
                        binding.tvDelayBadge.text = getString(R.string.proxy_delay_timeout)
                        binding.tvDelayBadge.setTextColor(Color.parseColor("#F87171"))
                        binding.tvDelayBadge.background = createPillDrawable(
                            fillColor = Color.parseColor("#1FF87171"),
                            strokeColor = Color.parseColor("#4DF87171"),
                            cornerDp = 12
                        )
                    }
                    else -> {
                        binding.tvDelayBadge.text = getString(R.string.proxy_tap_to_test)
                        binding.tvDelayBadge.setTextColor(
                            ContextCompat.getColor(this@ProxyManagerActivity, R.color.subtitle_accent)
                        )
                        binding.tvDelayBadge.background = createPillDrawable(
                            fillColor = Color.parseColor("#242B42"),
                            strokeColor = Color.parseColor("#3B4668"),
                            cornerDp = 12
                        )
                    }
                }
            }
        }
    }
}
