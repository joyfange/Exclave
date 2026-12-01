/******************************************************************************
 *                                                                            *
 * Copyright (C) 2021 by nekohasekai <contact-sagernet@sekai.icu>             *
 *                                                                            *
 * This program is free software: you can redistribute it and/or modify       *
 * it under the terms of the GNU General Public License as published by       *
 * the Free Software Foundation, either version 3 of the License, or          *
 *  (at your option) any later version.                                       *
 *                                                                            *
 * This program is distributed in the hope that it will be useful,            *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of             *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the              *
 * GNU General Public License for more details.                               *
 *                                                                            *
 * You should have received a copy of the GNU General Public License          *
 * along with this program. If not, see <http://www.gnu.org/licenses/>.       *
 *                                                                            *
 ******************************************************************************/

package io.nekohasekai.sagernet.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.listenForPackageChanges
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

object PackageCache {

    lateinit var installedPackages: Map<String, PackageInfo>
    lateinit var installedApps: Map<String, ApplicationInfo>
    lateinit var packageMap: Map<String, Int>
    val uidMap = HashMap<Int, HashSet<String>>()
    val loaded = Mutex(true)
    var registered = AtomicBoolean(false)

    fun register() {
        if (registered.getAndSet(true)) return
        reload()
        app.listenForPackageChanges(false) {
            reload()
            labelMap.clear()
            iconMap.clear()
        }
        loaded.unlock()
    }

    @SuppressLint("InlinedApi")
    fun reload() {
        installedPackages = if (DataStore.queryAllPackagesAlternativeMethod) {
            app.packageManager.getPackagesHoldingPermissions(
                arrayOf(Manifest.permission.INTERNET),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    PackageManager.MATCH_UNINSTALLED_PACKAGES
                } else {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_UNINSTALLED_PACKAGES
                }
            )
        } else {
            app.packageManager.getInstalledPackages(
                PackageManager.GET_PERMISSIONS or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            PackageManager.MATCH_UNINSTALLED_PACKAGES
                        } else {
                            @Suppress("DEPRECATION")
                            PackageManager.GET_UNINSTALLED_PACKAGES
                        }
            ).filter {
                when (it.packageName) {
                    "android" -> true
                    else -> it.requestedPermissions?.contains(Manifest.permission.INTERNET) == true
                }
            }
        }.associateBy { it.packageName }

        val installed = if (DataStore.queryAllPackagesAlternativeMethod) {
            installedPackages.map { it.value.applicationInfo }
        } else {
            app.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        }
        installedApps = installed.associateBy { it.packageName }
        packageMap = installed.associate { it.packageName to it.uid }
        uidMap.clear()
        for (info in installed) {
            val uid = info.uid
            uidMap.getOrPut(uid) { HashSet() }.add(info.packageName)
        }
    }

    operator fun get(uid: Int) = uidMap[uid]
    operator fun get(packageName: String) = packageMap[packageName]

    fun awaitLoadSync() {
        if (::packageMap.isInitialized) {
            return
        }
        if (!registered.get()) {
            register()
            return
        }
        runBlocking {
            loaded.withLock {
                // just await
            }
        }
    }

    // round 21: read from the traffic lists' background threads and the main thread at once
    private val labelMap = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** the label if it was loaded before (never asks the package manager: safe on the main thread) */
    fun cachedLabel(packageName: String): String? = labelMap[packageName]

    private val iconMap = java.util.concurrent.ConcurrentHashMap<String, android.graphics.drawable.Drawable.ConstantState>()

    /**
     * Round 21: app icons of the 流量 lists, loaded once per app instead of on every stats update
     * (1.5 s). [loadIcon] asks the package manager: call it off the main thread.
     */
    fun cachedIcon(packageName: String): android.graphics.drawable.Drawable? =
        iconMap[packageName]?.newDrawable(app.resources)

    fun loadIcon(packageName: String): android.graphics.drawable.Drawable? {
        cachedIcon(packageName)?.let { return it }
        val info = installedApps[packageName] ?: return null
        val icon = try {
            info.loadIcon(app.packageManager)
        } catch (_: Exception) {
            return null
        }
        icon.constantState?.let { iconMap[packageName] = it }
        return icon
    }

    fun loadLabel(packageName: String): String {
        var label = labelMap[packageName]
        if (label != null) return label
        val info = installedApps[packageName] ?: return packageName
        label = info.loadLabel(app.packageManager).toString()
        labelMap[packageName] = label
        return label
    }

}