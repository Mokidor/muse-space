package top.niunaijun.blackboxa.view.apps

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import cbfg.rvadapter.RVHolder
import cbfg.rvadapter.RVHolderFactory
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.databinding.ItemAppBinding

class AppsAdapter : RVHolderFactory() {

    companion object {
        private val PLACEHOLDER_ICON = ColorDrawable(Color.parseColor("#232A3D"))
    }

    override fun createViewHolder(parent: ViewGroup?, viewType: Int, item: Any): RVHolder<out Any> {
        return AppsVH(inflate(R.layout.item_app, parent))
    }

    class AppsVH(itemView: View) : RVHolder<AppInfo>(itemView) {
        val binding = ItemAppBinding.bind(itemView)

        init {
            binding.icon.scaleType = ImageView.ScaleType.FIT_CENTER
        }

        override fun setContent(item: AppInfo, isSelected: Boolean, payload: Any?) {
            binding.icon.setImageDrawable(item.icon ?: PLACEHOLDER_ICON)
            binding.name.text = item.name.ifBlank { item.packageName }
            val proxyLabel = item.proxyLabel.trim()
            if (proxyLabel.isNotEmpty()) {
                binding.proxyBadge.text = if (proxyLabel.startsWith("\uD83C\uDF10")) {
                    proxyLabel
                } else {
                    "\uD83C\uDF10 $proxyLabel"
                }
                binding.proxyBadge.visibility = View.VISIBLE
            } else {
                binding.proxyBadge.text = ""
                binding.proxyBadge.visibility = View.GONE
            }
        }
    }
}
