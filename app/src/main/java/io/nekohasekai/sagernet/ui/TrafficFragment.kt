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

package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.google.android.material.tabs.TabLayoutMediator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.AppStats
import io.nekohasekai.sagernet.databinding.LayoutTrafficBinding
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.widget.applyFloatingSearchStyle
import io.nekohasekai.sagernet.widget.followPager

class TrafficFragment : ToolbarFragment(R.layout.layout_traffic),
    Toolbar.OnMenuItemClickListener {

    lateinit var binding: LayoutTrafficBinding
    lateinit var adapter: TrafficAdapter
    private var searchView: SearchView? = null
    private var imeVisible = false

    // MIUI / HyperOS hide other apps from the package list until this permission is granted,
    // which leaves the 活动 / 统计 rows without app names and icons ("UID 10xxx").
    private val requestAppListPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && PackageCache.registered.get()) runOnDefaultDispatcher {
            PackageCache.reload()
        }
    }

    private fun checkAppListPermission() {
        val context = requireContext()
        val supported = try {
            context.packageManager.getPermissionInfo(GET_INSTALLED_APPS, 0)
            true
        } catch (_: Exception) {
            false
        }
        if (supported && ContextCompat.checkSelfPermission(context, GET_INSTALLED_APPS) != PackageManager.PERMISSION_GRANTED) {
            // ask once per app start, not every time 流量 is opened after the user declined
            if (appListPermissionAsked) return
            appListPermissionAsked = true
            requestAppListPermission.launch(GET_INSTALLED_APPS)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (savedInstanceState == null) checkAppListPermission()
        // a 创建路由 dialog that was open before a rotation / config change
        savedInstanceState?.getBundle(STATE_ROUTE_WIZARD)?.let { state ->
            routeWizard?.dismiss()
            routeWizard = newRouteWizard(0, null, state).also { it.restore(state) }
        }

        toolbar.setTitle(R.string.menu_traffic)
        toolbar.inflateMenu(R.menu.traffic_menu)
        toolbar.setOnMenuItemClickListener(this)
        query = savedInstanceState?.getString(STATE_QUERY) ?: ""
        toolbar.menu.findItem(R.id.action_search)?.let { item ->
            val searchView = item.actionView as? SearchView ?: return@let
            this.searchView = searchView
            searchView.applyFloatingSearchStyle()
            searchView.queryHint = getString(R.string.traffic_search_hint)
            if (query.isNotEmpty()) {
                // expanding clears the box: put the saved query back afterwards
                val saved = query
                view.post {
                    if (!isAdded) return@post
                    item.expandActionView()
                    searchView.setQuery(saved, false)
                    searchView.clearFocus()
                }
            }
            searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(text: String?): Boolean {
                    searchView.clearFocus()
                    return true
                }

                override fun onQueryTextChange(text: String?): Boolean {
                    val newQuery = text?.trim() ?: ""
                    if (newQuery != query) {
                        query = newQuery
                        // filter the last stats at once instead of waiting for the next update
                        emitStats(lastStats)
                    }
                    return true
                }
            })
        }
        ViewCompat.setOnApplyWindowInsetsListener(view.findViewById(R.id.traffic_tab)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            // keyboard dismissed (back / hide key) while the search box still has focus: drop the
            // focus, otherwise SearchView re-opens the keyboard whenever the window regains focus
            val ime = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (imeVisible && !ime) v.post { searchView?.takeIf { it.hasFocus() }?.clearFocus() }
            imeVisible = ime
            v.updatePadding(
                left = bars.left,
                right = bars.right,
            )
            insets
        }

        binding = LayoutTrafficBinding.bind(view)
        adapter = TrafficAdapter()
        binding.trafficPager.adapter = adapter

        TabLayoutMediator(binding.trafficTab, binding.trafficPager) { tab, position ->
            tab.text = when (position) {
                0 -> getString(R.string.traffic_active)
                else -> getString(R.string.traffic_stats)
            }
            tab.view.setOnLongClickListener { // clear toast
                true
            }
        }.attach()
        binding.trafficTab.followPager(binding.trafficPager)

        (requireActivity() as MainActivity).connection.trafficTimeout = 1500

        (requireActivity() as? MainActivity)?.onBackPressedCallback?.isEnabled = true
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_all_connections -> {
                startActivity(Intent(requireContext(), ConnectionsActivity::class.java))
            }
            R.id.action_clear_traffic_statistics -> {
                (requireActivity() as MainActivity).connection.service?.resetTrafficStats()
                runOnDefaultDispatcher {
                    emitStats(emptyList())
                }
            }
        }
        return true
    }

    inner class TrafficAdapter() : FragmentStateAdapter(this) {

        override fun getItemCount(): Int {
            return 2
        }

        override fun createFragment(position: Int): Fragment {
            return when (position) {
                0 -> ActiveFragment()
                else -> StatsFragment()
            }
        }

    }

    // added on the main thread (when 活动 / 统计 build their views) while emitStats iterates on a
    // background thread: a plain list throws ConcurrentModificationException there
    val listeners = java.util.concurrent.CopyOnWriteArrayList<(List<AppStats>) -> Unit>()

    /** app name / package filter of the 活动 and 统计 lists */
    @Volatile
    var query = ""

    @Volatile
    var lastStats: List<AppStats> = emptyList()
        private set

    /**
     * Round 21: whether the service sent stats since this page opened. Until then the lists show an
     * empty page instead of 暂无数据 / 应用流量统计已禁用 (those were shown while the service was
     * still being bound or its first round was on the way).
     */
    @Volatile
    var statsReceived = false
        private set

    /** Whether the app of [uid] matches [query] by name, package name or UID. Call off the main thread. */
    fun matches(uid: Int): Boolean {
        val q = query
        if (q.isEmpty()) return true
        if (uid.toString().contains(q)) return true
        PackageCache.awaitLoadSync()
        val packages = if (uid == 1000) setOf("android") else PackageCache.uidMap[uid]?.toSet() ?: emptySet()
        return packages.any { it.contains(q, true) || PackageCache.loadLabel(it).contains(q, true) }
    }

    fun emitStats(statsList: List<AppStats>, fromService: Boolean = false) {
        if (fromService) statsReceived = true
        lastStats = statsList
        runOnDefaultDispatcher {
            for (listener in listeners) listener(statsList)
        }
    }

    /** round 21: the service connected / disconnected or the proxy started / stopped */
    fun serviceStateChanged(started: Boolean) {
        if (!started) {
            statsReceived = false
            emitStats(emptyList())
        } else {
            // the connected service answers trafficStatsEnabled now: refresh the empty-page text
            emitStats(lastStats)
        }
    }

    /**
     * Leaving the page (e.g. opening a connection list from 活动) with the search box focused made
     * the keyboard come back on return: AppCompat's SearchView asks for the keyboard again when its
     * window regains focus. Drop the focus and hide the keyboard on the way out; on return it opens
     * only when the user taps the search box.
     */
    override fun onPause() {
        super.onPause()
        val search = searchView ?: return
        if (search.hasFocus()) {
            ContextCompat.getSystemService(requireContext(), InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(search.windowToken, 0)
            search.clearFocus()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        searchView = null
    }

    override fun onStart() {
        super.onStart()

        (requireActivity() as MainActivity).connection.trafficTimeout = 1500
    }

    override fun onStop() {
        super.onStop()

        (requireActivity() as MainActivity).connection.trafficTimeout = 0
    }

    override fun onDestroy() {
        super.onDestroy()
        routeWizard?.dismiss()
        routeWizard = null

        (requireActivity() as MainActivity).connection.trafficTimeout = 0
    }

    val createRule = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            (requireActivity() as MainActivity).ruleCreated()
        }
    }

    private var routeWizard: RouteWizard? = null

    val selectProfile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = if (it.resultCode == Activity.RESULT_OK) {
            it.data?.getLongExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 0L) ?: 0L
        } else 0L
        routeWizard?.onProfilePicked(id)
    }

    private fun newRouteWizard(uid: Int, packageName: String?, state: Bundle?): RouteWizard {
        val pickProfile = { selectProfile.launch(Intent(requireContext(), ProfileSelectActivity::class.java)) }
        val onCreated = { count: Int, skipped: Int ->
            // the rules are saved in the background; the page may be gone by then
            if (isAdded) {
                val message = RouteWizard.resultMessage(requireContext(), count, skipped)
                if (count > 0) {
                    (requireActivity() as MainActivity).ruleCreated(message)
                } else {
                    snackbar(message).show()
                }
            }
        }
        val editor = { intent: Intent -> createRule.launch(intent) }
        return if (state != null) {
            RouteWizard.fromState(requireActivity(), state, pickProfile, onCreated, editor)
        } else {
            RouteWizard(requireActivity(), uid, packageName, pickProfile, onCreated, editor)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        routeWizard?.saveState()?.let { outState.putBundle(STATE_ROUTE_WIZARD, it) }
        outState.putString(STATE_QUERY, query)
    }

    inner class ItemMenuListener(val stats: AppStats, val packageName: String?) : PopupMenu.OnMenuItemClickListener {
        override fun onMenuItemClick(item: MenuItem): Boolean {
            when (item.itemId) {
                R.id.copy_label -> {
                    packageName?.let {
                        PackageCache.awaitLoadSync()
                        val success = SagerNet.trySetPrimaryClip(PackageCache.loadLabel(it))
                        snackbar(if (success) R.string.copy_success else R.string.copy_failed).show()
                    }
                }
                R.id.copy_package_name -> {
                    packageName?.let {
                        val success = SagerNet.trySetPrimaryClip(it)
                        snackbar(if (success) R.string.copy_success else R.string.copy_failed).show()
                    }
                }
                R.id.create_rule -> {
                    routeWizard?.dismiss()
                    routeWizard = newRouteWizard(stats.uid, packageName, null).also {
                        it.start((requireActivity() as MainActivity).connection.service)
                    }
                }
            }
            return true
        }

    }


    private companion object {
        const val GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS"
        const val STATE_ROUTE_WIZARD = "routeWizard"
        const val STATE_QUERY = "query"
        var appListPermissionAsked = false
    }

}
