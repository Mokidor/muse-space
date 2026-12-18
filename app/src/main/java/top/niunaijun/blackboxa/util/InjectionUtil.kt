package top.niunaijun.blackboxa.util

import top.niunaijun.blackboxa.data.AppsRepository
import top.niunaijun.blackboxa.data.GmsRepository
import top.niunaijun.blackboxa.view.apps.AppsFactory
import top.niunaijun.blackboxa.view.gms.GmsFactory
import top.niunaijun.blackboxa.view.list.ListFactory

object InjectionUtil {

    private val appsRepository = AppsRepository()
    private val gmsRepository = GmsRepository()

    fun getAppsFactory(): AppsFactory = AppsFactory(appsRepository)

    fun getListFactory(): ListFactory = ListFactory(appsRepository)

    fun getGmsFactory(): GmsFactory = GmsFactory(gmsRepository)
}
