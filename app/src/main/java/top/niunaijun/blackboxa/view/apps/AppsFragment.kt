package top.niunaijun.blackboxa.view.apps

import android.Manifest
import android.graphics.Point
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import cbfg.rvadapter.RVAdapter
import com.afollestad.materialdialogs.MaterialDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.data.AppsRepository
import top.niunaijun.blackboxa.databinding.FragmentAppsBinding
import top.niunaijun.blackboxa.util.HostPermissionHelper
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.ShortcutUtil
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.base.LoadingActivity
import top.niunaijun.blackboxa.view.main.MainActivity
import top.niunaijun.blackboxa.view.proxy.ProxyManagerActivity
import java.util.*
import kotlin.math.abs



class AppsFragment : Fragment() {

    var userID: Int = 0

    private lateinit var viewModel: AppsViewModel

    private lateinit var mAdapter: RVAdapter<AppInfo>

    private val viewBinding: FragmentAppsBinding by inflate()

    private var popupMenu: PopupMenu? = null

    private var pendingMicLaunchPkg: String? = null
    private var pendingMicLaunchReady: Boolean = false

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            if (!pendingMicLaunchPkg.isNullOrBlank()) {
                pendingMicLaunchReady = true
                consumePendingMicLaunchIfReady()
            }
        }

    companion object {
        private const val TAG = "AppsFragment"
        private const val STATE_PENDING_MIC_LAUNCH_PKG = "state_pending_mic_launch_pkg"
        private const val STATE_PENDING_MIC_LAUNCH_READY = "state_pending_mic_launch_ready"
        
        fun newInstance(userID:Int): AppsFragment {
            val fragment = AppsFragment()
            val bundle = bundleOf("userID" to userID)
            fragment.arguments = bundle
            return fragment
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val savedUserId = savedInstanceState?.getInt("userID", 0) ?: 0
        userID = arguments?.getInt("userID", savedUserId) ?: savedUserId
        if (savedInstanceState != null) {
            pendingMicLaunchPkg = savedInstanceState.getString(STATE_PENDING_MIC_LAUNCH_PKG)
            pendingMicLaunchReady =
                savedInstanceState.getBoolean(STATE_PENDING_MIC_LAUNCH_READY, false)
        }
        try {
            viewModel =
                ViewModelProvider(this, InjectionUtil.getAppsFactory()).get(AppsViewModel::class.java)
        } catch (e: Exception) {
            Log.e(TAG, "Error in onCreate: ${e.message}")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("userID", userID)
        if (!pendingMicLaunchPkg.isNullOrBlank()) {
            outState.putString(STATE_PENDING_MIC_LAUNCH_PKG, pendingMicLaunchPkg)
        }
        if (pendingMicLaunchReady) {
            outState.putBoolean(STATE_PENDING_MIC_LAUNCH_READY, true)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        try {
            viewBinding.stateView.showEmpty()

            mAdapter =
                RVAdapter<AppInfo>(requireContext(), AppsAdapter()).bind(viewBinding.recyclerView)

            viewBinding.recyclerView.adapter = mAdapter
            
            
            val screenWidthDp = resources.configuration.screenWidthDp
            val spanCount = if (screenWidthDp >= 520) 5 else 3
            val layoutManager = GridLayoutManager(requireContext(), spanCount)
            layoutManager.isItemPrefetchEnabled = true
            layoutManager.initialPrefetchItemCount = 8
            viewBinding.recyclerView.layoutManager = layoutManager
            
            
            viewBinding.recyclerView.setItemViewCacheSize(20)
            viewBinding.recyclerView.setHasFixedSize(true)

            val touchCallBack = AppsTouchCallBack { from, to ->
                try {
                    onItemMove(from, to)
                    viewModel.updateSortLiveData.postValue(true)
                } catch (e: Exception) {
                    Log.e(TAG, "Error in touch callback: ${e.message}")
                }
            }

            val itemTouchHelper = ItemTouchHelper(touchCallBack)
            itemTouchHelper.attachToRecyclerView(viewBinding.recyclerView)

            mAdapter.setItemClickListener { _, data, _ ->
                try {
                    handleAppClick(data)
                } catch (e: Exception) {
                    Log.e(TAG, "Error launching app: ${e.message}")
                    hideLoading()
                }
            }

            interceptTouch()
            setOnLongClick()
            return viewBinding.root
        } catch (e: Exception) {
            Log.e(TAG, "Error in onCreateView: ${e.message}")
            
            return View(requireContext())
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        try {
            super.onViewCreated(view, savedInstanceState)
            initData()
        } catch (e: Exception) {
            Log.e(TAG, "Error in onViewCreated: ${e.message}")
        }
    }

    override fun onStart() {
        try {
            super.onStart()
            consumePendingMicLaunchIfReady()
            
            
            try {
                BlackBoxCore.get().addServiceAvailableCallback {
                    Log.d(TAG, "Services became available, refreshing app list")
                    
                    viewModel.getInstalledAppsWithRetry(userID)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error registering service available callback: ${e.message}")
            }
            
            viewModel.getInstalledAppsWithRetry(userID)
        } catch (e: Exception) {
            Log.e(TAG, "Error in onStart: ${e.message}")
        }
    }

    
    private fun interceptTouch() {
        try {
            val point = Point()
            var isScrolling = false
            var scrollStartTime = 0L
            
            viewBinding.recyclerView.setOnTouchListener { _, e ->
                try {
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            
                            isScrolling = false
                            scrollStartTime = System.currentTimeMillis()
                            point.set(0, 0)
                        }
                        
                        MotionEvent.ACTION_UP -> {
                            val scrollDuration = System.currentTimeMillis() - scrollStartTime
                            
                            
                            if (!isScrolling && !isMove(point, e) && scrollDuration < 500) {
                                try {
                                    popupMenu?.show()
                                } catch (e: Exception) {
                                    Log.e(TAG, "Error showing popup menu: ${e.message}")
                                }
                            }
                            
                            popupMenu = null
                            point.set(0, 0)
                            isScrolling = false
                        }

                        MotionEvent.ACTION_MOVE -> {
                            if (point.x == 0 && point.y == 0) {
                                point.x = e.rawX.toInt()
                                point.y = e.rawY.toInt()
                            }
                            
                            
                            if (isMove(point, e)) {
                                isScrolling = true
                                popupMenu?.dismiss()
                            }
                            
                            
                            isDownAndUp(point, e)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error in touch listener: ${e.message}")
                }
                return@setOnTouchListener false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in interceptTouch: ${e.message}")
        }
    }

    private fun isMove(point: Point, e: MotionEvent): Boolean {
        return try {
            val max = 40

            val x = point.x
            val y = point.y

            val xU = abs(x - e.rawX)
            val yU = abs(y - e.rawY)
            xU > max || yU > max
        } catch (e: Exception) {
            Log.e(TAG, "Error in isMove: ${e.message}")
            false
        }
    }

    private fun isDownAndUp(point: Point, e: MotionEvent) {
        try {
            val min = 10
            val y = point.y
            val yU = y - e.rawY

            if (abs(yU) > min) {
                try {
                    (requireActivity() as? MainActivity)?.showFloatButton(yU < 0)
                } catch (e: Exception) {
                    Log.e(TAG, "Error showing/hiding float button: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in isDownAndUp: ${e.message}")
        }
    }

    private fun onItemMove(fromPosition: Int, toPosition: Int) {
        try {
            
            val items = mAdapter.getItems()
            if (fromPosition < 0 || toPosition < 0 || 
                fromPosition >= items.size || toPosition >= items.size) {
                Log.w(TAG, "Invalid positions for move: from=$fromPosition, to=$toPosition, size=${items.size}")
                return
            }
            
            if (fromPosition < toPosition) {
                for (i in fromPosition until toPosition) {
                    try {
                        Collections.swap(items, i, i + 1)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error swapping items at position $i: ${e.message}")
                        return
                    }
                }
            } else {
                for (i in fromPosition downTo toPosition + 1) {
                    try {
                        Collections.swap(items, i, i - 1)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error swapping items at position $i: ${e.message}")
                        return
                    }
                }
            }
            
            try {
                mAdapter.notifyItemMoved(fromPosition, toPosition)
            } catch (e: Exception) {
                Log.e(TAG, "Error notifying item moved: ${e.message}")
                
                mAdapter.notifyDataSetChanged()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in onItemMove: ${e.message}")
        }
    }

    private fun handleAppClick(data: AppInfo) {
        if (data.packageName == AppsRepository.GOOGLE_FOLDER_PKG) {
            showGoogleFolderDialog()
            return
        }
        val needsGms = try {
            AppsRepository.requiresGms(data.packageName, userID) &&
                BlackBoxCore.get().isSupportGms &&
                !BlackBoxCore.get().isInstallGms(userID)
        } catch (_: Throwable) {
            false
        }
        if (needsGms) {
            showEnableGmsDialog(data)
            return
        }
        proceedAfterGmsCheck(data.packageName)
    }

    private fun showEnableGmsDialog(data: AppInfo) {
        val act = activity
        if (act == null || act.isFinishing || act.isDestroyed) return
        MaterialDialog(act).show {
            title(R.string.gms_required_title)
            message(text = getString(R.string.gms_required_message, data.name))
            positiveButton(R.string.gms_enable_and_launch) {
                if (act.isFinishing || act.isDestroyed) return@positiveButton
                val loadingAct = act as? LoadingActivity
                act.lifecycleScope.launch {
                    loadingAct?.showLoading()
                    val result = try {
                        withContext(Dispatchers.IO) {
                            try {
                                BlackBoxCore.get().installGms(userID)
                            } catch (t: Throwable) {
                                Log.e(TAG, "Error enabling GMS for user=$userID: ${t.message}")
                                null
                            }
                        }
                    } finally {
                        loadingAct?.hideLoading()
                    }
                    if (!isAdded || act.isFinishing || act.isDestroyed) return@launch
                    if (result != null && result.success) {
                        viewModel.getInstalledApps(userID)
                        proceedAfterGmsCheck(data.packageName)
                    } else {
                        val errMsg = result?.msg?.takeIf { it.isNotBlank() }
                            ?: getString(R.string.gms_enable_failed)
                        toast(errMsg)
                    }
                }
            }
            neutralButton(R.string.launch_directly) {
                if (isAdded && !act.isFinishing && !act.isDestroyed) {
                    proceedAfterGmsCheck(data.packageName)
                }
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun proceedAfterGmsCheck(packageName: String) {
        val ctx = context ?: return
        if (packageName == AppsRepository.MUSE_PKG &&
            !HostPermissionHelper.hasRecordAudio(ctx) &&
            !HostPermissionHelper.shouldSkipMuseMicPrompt(ctx)
        ) {
            showMuseMicPromptDialog(packageName)
            return
        }
        launchAppDirectly(packageName)
    }

    private fun showMuseMicPromptDialog(packageName: String) {
        val act = activity
        if (act == null || act.isFinishing || act.isDestroyed) return
        MaterialDialog(act).show {
            title(R.string.mic_permission_prompt_title)
            message(R.string.mic_permission_prompt_message)
            positiveButton(R.string.mic_permission_grant_and_launch) {
                if (!isAdded || act.isFinishing || act.isDestroyed) return@positiveButton
                pendingMicLaunchPkg = packageName
                pendingMicLaunchReady = false
                try {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } catch (t: Throwable) {
                    Log.e(TAG, "Error launching mic permission request: ${t.message}")
                    pendingMicLaunchPkg = null
                    pendingMicLaunchReady = false
                    if (isAdded && !act.isFinishing && !act.isDestroyed) {
                        launchAppDirectly(packageName)
                    }
                }
            }
            neutralButton(R.string.launch_directly) {
                if (isAdded && !act.isFinishing && !act.isDestroyed) {
                    launchAppDirectly(packageName)
                }
            }
            negativeButton(R.string.no_reminders) {
                HostPermissionHelper.setSkipMuseMicPrompt(act, true)
                if (isAdded && !act.isFinishing && !act.isDestroyed) {
                    launchAppDirectly(packageName)
                }
            }
        }
    }

    private fun consumePendingMicLaunchIfReady() {
        if (!pendingMicLaunchReady) return
        val pkg = pendingMicLaunchPkg
        if (pkg.isNullOrBlank()) {
            pendingMicLaunchPkg = null
            pendingMicLaunchReady = false
            return
        }
        val act = activity
        if (!isAdded || view == null || act == null || act.isFinishing || act.isDestroyed ||
            !this::viewModel.isInitialized
        ) {
            return
        }
        pendingMicLaunchPkg = null
        pendingMicLaunchReady = false
        launchAppDirectly(pkg)
    }

    private fun launchAppDirectly(packageName: String) {
        showLoading()
        viewModel.launchApk(packageName, userID)
    }

    private fun showGoogleFolderDialog() {
        try {
            val googleApps = AppsRepository.googleFolderApps[userID].orEmpty()
            if (googleApps.isEmpty()) {
                return
            }
            val labels = googleApps.map { it.name }.toTypedArray()
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("Google (${googleApps.size})")
                .setItems(labels) { _, which ->
                    val target = googleApps.getOrNull(which) ?: return@setItems
                    try {
                        showLoading()
                        viewModel.launchApk(target.packageName, userID)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error launching Google app: ${e.message}")
                        hideLoading()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } catch (e: Exception) {
            Log.e(TAG, "Error showing Google folder dialog: ${e.message}")
        }
    }

    private fun setOnLongClick() {
        try {
            mAdapter.setItemLongClickListener { view, data, _ ->
                try {
                    if (data.packageName == AppsRepository.GOOGLE_FOLDER_PKG) {
                        showGoogleFolderDialog()
                        return@setItemLongClickListener
                    }
                    popupMenu = PopupMenu(requireContext(),view).also {
                        it.inflate(R.menu.app_menu)
                        it.setOnMenuItemClickListener { item ->
                            try {
                                when (item.itemId) {
                                    R.id.app_proxy -> {
                                        ProxyManagerActivity.startForApp(
                                            requireContext(),
                                            userID,
                                            data.packageName,
                                            data.name
                                        )
                                    }

                                    R.id.app_remove -> {
                                        if (data.isXpModule) {
                                            toast(R.string.uninstall_module_toast)
                                        } else {
                                            unInstallApk(data)
                                        }
                                    }

                                    R.id.app_clear -> {
                                        clearApk(data)
                                    }

                                    R.id.app_stop -> {
                                        stopApk(data)
                                    }

                                    R.id.app_shortcut -> {
                                        ShortcutUtil.createShortcut(requireContext(), userID, data)
                                    }
                                }
                                return@setOnMenuItemClickListener true
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in menu item click: ${e.message}")
                                return@setOnMenuItemClickListener false
                            }
                        }
                        it.show()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error in long click: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in setOnLongClick: ${e.message}")
        }
    }
    
    private fun initData() {
        try {
            viewBinding.stateView.showLoading()
            viewModel.getInstalledApps(userID)
            viewModel.appsLiveData.observe(viewLifecycleOwner) {
                try {
                    if (it != null) {
                        mAdapter.setItems(it)
                        if (it.isEmpty()) {
                            viewBinding.stateView.showEmpty()
                        } else {
                            viewBinding.stateView.showContent()
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error observing apps data: ${e.message}")
                }
            }

            viewModel.resultLiveData.observe(viewLifecycleOwner) {
                try {
                    if (!TextUtils.isEmpty(it)) {
                        hideLoading()
                        requireContext().toast(it)
                        viewModel.getInstalledApps(userID)
                        scanUser()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error observing result data: ${e.message}")
                }
            }

            viewModel.launchLiveData.observe(viewLifecycleOwner) {
                try {
                    it?.run {
                        hideLoading()
                        if (!it) {
                            toast(R.string.start_fail)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error observing launch data: ${e.message}")
                }
            }

            viewModel.updateSortLiveData.observe(viewLifecycleOwner) {
                try {
                    if (this::mAdapter.isInitialized) {
                        viewModel.updateApkOrder(userID, mAdapter.getItems())
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error observing sort data: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in initData: ${e.message}")
        }
    }

    override fun onStop() {
        try {
            super.onStop()
            viewModel.resultLiveData.value = null
            viewModel.launchLiveData.value = null
        } catch (e: Exception) {
            Log.e(TAG, "Error in onStop: ${e.message}")
        }
    }

    private fun unInstallApk(info: AppInfo) {
        try {
            MaterialDialog(requireContext()).show {
                title(R.string.uninstall_app)
                message(text = getString(R.string.uninstall_app_hint, info.name))
                positiveButton(R.string.done) {
                    try {
                        showLoading()
                        viewModel.unInstall(info.packageName, userID)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error uninstalling app: ${e.message}")
                        hideLoading()
                    }
                }
                negativeButton(R.string.cancel)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing uninstall dialog: ${e.message}")
        }
    }

    
    private fun stopApk(info: AppInfo) {
        try {
            MaterialDialog(requireContext()).show {
                title(R.string.app_stop)
                message(text = getString(R.string.app_stop_hint,info.name))
                positiveButton(R.string.done) {
                    try {
                        BlackBoxCore.get().stopPackage(info.packageName, userID)
                        toast(getString(R.string.is_stop,info.name))
                    } catch (e: Exception) {
                        Log.e(TAG, "Error stopping app: ${e.message}")
                    }
                }
                negativeButton(R.string.cancel)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing stop dialog: ${e.message}")
        }
    }

    
    private fun clearApk(info: AppInfo) {
        try {
            MaterialDialog(requireContext()).show {
                title(R.string.app_clear)
                message(text = getString(R.string.app_clear_hint,info.name))
                positiveButton(R.string.done) {
                    try {
                        showLoading()
                        viewModel.clearApkData(info.packageName, userID)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error clearing app data: ${e.message}")
                        hideLoading()
                    }
                }
                negativeButton(R.string.cancel)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing clear dialog: ${e.message}")
        }
    }

    fun installApk(source: String) {
        try {
            showLoading()
            viewModel.install(source, userID)
        } catch (e: Exception) {
            Log.e(TAG, "Error installing APK: ${e.message}")
            hideLoading()
        }
    }

    private fun scanUser() {
        try {
            (requireActivity() as? MainActivity)?.scanUser()
        } catch (e: Exception) {
            Log.e(TAG, "Error scanning user: ${e.message}")
        }
    }

    private fun showLoading() {
        try {
            if(requireActivity() is LoadingActivity){
                (requireActivity() as LoadingActivity).showLoading()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error showing loading: ${e.message}")
        }
    }

    private fun hideLoading() {
        try {
            if(requireActivity() is LoadingActivity){
                (requireActivity() as LoadingActivity).hideLoading()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error hiding loading: ${e.message}")
        }
    }
}
