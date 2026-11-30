/******************************************************************************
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
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SearchView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ConnectionInfo
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutConnectionDetailBinding
import io.nekohasekai.sagernet.databinding.LayoutConnectionItemBinding
import io.nekohasekai.sagernet.databinding.LayoutConnectionsBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.utils.FormatFileSizeCompat
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.widget.applyFloatingSearchStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Per-connection view of the Traffic page: one app (EXTRA_UID) or all apps.
 * Shows protocol, destination (sniffed domain when known), speed / total, outbound node or direct,
 * with an active / closed filter, sorting, a detail sheet and closing connections.
 */
class ConnectionsActivity : ThemedActivity(), SagerConnection.Callback {

    companion object {
        const val EXTRA_UID = "uid"
        private const val STATE_SORT = "sort"
        private const val CLOSED_REFRESH_INTERVAL = 10_000L
        private const val STATE_ROUTE_WIZARD = "routeWizard"
        private const val STATE_QUERY = "query"

        private const val SORT_TIME = 0
        private const val SORT_UPLOAD = 1
        private const val SORT_DOWNLOAD = 2
        private const val SORT_TRAFFIC = 3
        private const val SORT_SPEED = 4
        private const val SORT_HOST = 5
    }

    private class Row(
        val info: ConnectionInfo,
        val outbound: OutboundNameResolver.Outbound,
        val appLabel: String,
        val uplinkSpeed: Long,
        val downlinkSpeed: Long,
    )

    private lateinit var binding: LayoutConnectionsBinding
    private val adapter = ConnectionAdapter()
    private val connection = SagerConnection()
    private var uid = -1
    private var showClosed = false
    private var sort = SORT_TIME
    private var poller: Job? = null
    private var closeAllItem: MenuItem? = null
    /** host / domain / destination filter from the search box (lowercase) */
    @Volatile
    private var query = ""

    // id -> (uplink, downlink, time) of the previous poll, for speeds
    private val previous = HashMap<Long, Triple<Long, Long, Long>>()
    private val icons = HashMap<Int, Drawable?>()
    private val loadingIcons = HashSet<Int>()

    private val selectProfile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = if (it.resultCode == Activity.RESULT_OK) {
            it.data?.getLongExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 0L) ?: 0L
        } else 0L
        routeWizard?.onProfilePicked(id)
    }
    private var routeWizard: RouteWizard? = null

    private val openEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) ruleCreated()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = LayoutConnectionsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        uid = intent.getIntExtra(EXTRA_UID, -1)
        sort = savedInstanceState?.getInt(STATE_SORT, SORT_TIME) ?: SORT_TIME
        query = savedInstanceState?.getString(STATE_QUERY) ?: ""
        // a 创建路由 dialog that was open before a rotation / config change
        savedInstanceState?.getBundle(STATE_ROUTE_WIZARD)?.let { state ->
            routeWizard = newRouteWizard(state.getInt("uid"), state.getString("package"), state).also { it.restore(state) }
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.connectionList) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                left = bars.left + dp2px(4),
                right = bars.right + dp2px(4),
                bottom = bars.bottom + dp2px(4),
            )
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.filterBar) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(left = bars.left + dp2px(16), right = bars.right + dp2px(16))
            insets
        }

        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_navigation_close)
            setTitle(R.string.connections_all)
        }
        if (uid >= 0) runOnDefaultDispatcher {
            PackageCache.awaitLoadSync()
            val label = ConnectionUtils.labelOf(uid)
            val packageName = ConnectionUtils.packageNameOf(uid)
            onMainDispatcher {
                supportActionBar?.title = label
                supportActionBar?.subtitle = if (packageName != null) "$packageName ($uid)" else "UID $uid"
            }
        }

        binding.connectionList.layoutManager = LinearLayoutManager(this)
        binding.connectionList.adapter = adapter
        binding.connectionList.itemAnimator = null

        binding.filterGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            showClosed = checkedIds.contains(R.id.filter_closed)
            // toggled in place: re-creating the menu would collapse the search box and drop its query
            closeAllItem?.isVisible = !showClosed
            if (poller?.isActive == true) {
                // restart so the new tab is loaded at once and gets its own interval;
                // cancelling also drops a still running query of the old tab
                poller?.cancel()
                poller = null
                startPolling()
            } else {
                refreshNow()
            }
        }

        connection.connect(this, this)
    }

    override fun snackbarInternal(text: CharSequence): Snackbar {
        return Snackbar.make(binding.coordinator, text, Snackbar.LENGTH_LONG)
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        if (!state.canStop) {
            adapter.submit(emptyList())
            updateHolder(0)
        }
    }

    override fun onServiceConnected(service: ISagerNetService) {
        // the bind can complete after the page was already left: poll only while it is visible
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startPolling()
    }

    override fun onServiceDisconnected() {
        poller?.cancel()
        poller = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SORT, sort)
        outState.putString(STATE_QUERY, query)
        routeWizard?.saveState()?.let { outState.putBundle(STATE_ROUTE_WIZARD, it) }
    }

    override fun onStart() {
        super.onStart()
        if (connection.service != null) startPolling()
    }

    override fun onStop() {
        poller?.cancel()
        poller = null
        super.onStop()
    }

    override fun onDestroy() {
        routeWizard?.dismiss()
        routeWizard = null
        connection.disconnect(this)
        super.onDestroy()
    }

    private fun startPolling() {
        if (poller?.isActive == true) return
        poller = lifecycleScope.launch {
            while (isActive) {
                refresh()
                // closed connections do not change: only new ones get added, so that list is refreshed
                // every 10 s (and at once on tab switch / sort change) instead of every second
                delay(if (showClosed) CLOSED_REFRESH_INTERVAL else 1000L)
            }
        }
    }

    private fun refreshNow() {
        lifecycleScope.launch { refresh() }
    }

    private suspend fun refresh() {
        val service = connection.service
        val closed = showClosed
        val sortBy = sort
        val filter = query
        val rows = withContext(Dispatchers.Default) {
            val list = try {
                service?.getConnections(uid, !closed, closed)?.data ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
            PackageCache.awaitLoadSync()
            val resolver = OutboundNameResolver()
            val now = System.currentTimeMillis()
            val labels = HashMap<Int, String>()
            val rows = synchronized(previous) { list.map { info ->
                var up = 0L
                var down = 0L
                if (info.isActive) {
                    previous[info.id]?.let { (lastUp, lastDown, lastTime) ->
                        val seconds = (now - lastTime) / 1000.0
                        if (seconds > 0.2) {
                            up = ((info.uplink - lastUp) / seconds).toLong().coerceAtLeast(0L)
                            down = ((info.downlink - lastDown) / seconds).toLong().coerceAtLeast(0L)
                        }
                    }
                }
                Row(
                    info, resolver.resolve(info.outbound),
                    labels.getOrPut(info.uid) { ConnectionUtils.labelOf(info.uid) },
                    up, down
                )
            }.also {
                if (!closed) {
                    previous.clear()
                    list.forEach { previous[it.id] = Triple(it.uplink, it.downlink, now) }
                }
            } }.let { all ->
                if (filter.isEmpty()) all else all.filter { row ->
                    row.info.host.contains(filter, true) || row.info.destination.contains(filter, true) ||
                            (uid < 0 && row.appLabel.contains(filter, true))
                }
            }
            when (sortBy) {
                SORT_UPLOAD -> rows.sortedByDescending { it.info.uplink }
                SORT_DOWNLOAD -> rows.sortedByDescending { it.info.downlink }
                SORT_TRAFFIC -> rows.sortedByDescending { it.info.uplink + it.info.downlink }
                SORT_SPEED -> rows.sortedByDescending { it.uplinkSpeed + it.downlinkSpeed }
                SORT_HOST -> rows.sortedBy { it.info.host }
                else -> rows.sortedByDescending { if (closed) it.info.end else it.info.start }
            }
        }
        // a refresh started before a tab switch, sort change or new search finishes after it:
        // drop its rows instead of showing the old tab until the next poll
        if (closed != showClosed || sortBy != sort || filter != query) return
        adapter.submit(rows)
        updateHolder(rows.size)
    }

    private fun updateHolder(count: Int) {
        binding.holder.isVisible = count == 0
        binding.summary.text = count.toString()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // re-created on every tab switch: the typed query is kept in [query] and put back
        menu.add(0, 3, 0, android.R.string.search_go).apply {
            setIcon(R.drawable.ic_baseline_manage_search_24)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
            val searchView = SearchView(supportActionBar?.themedContext ?: this@ConnectionsActivity)
            searchView.applyFloatingSearchStyle()
            searchView.queryHint = getString(R.string.connection_search_hint)
            actionView = searchView
            if (query.isNotEmpty()) {
                // expanding clears the box: put the saved query back afterwards
                val saved = query
                val item = this
                binding.root.post {
                    if (isFinishing || isDestroyed) return@post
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
                        refreshNow()
                    }
                    return true
                }
            })
        }
        val sortMenu = menu.addSubMenu(0, 0, 0, R.string.group_order)
        sortMenu.item.setIcon(R.drawable.ic_round_sort)
        // round 16: an icon on every menu row (Re-NekoBox)
        val sorts = listOf(
            Triple(SORT_TIME, R.string.connection_sort_time, R.drawable.ic_round_schedule),
            Triple(SORT_UPLOAD, R.string.connection_sort_upload, R.drawable.ic_round_upload),
            Triple(SORT_DOWNLOAD, R.string.connection_sort_download, R.drawable.ic_round_download),
            Triple(SORT_TRAFFIC, R.string.connection_sort_traffic, R.drawable.ic_round_data_usage),
            Triple(SORT_SPEED, R.string.connection_sort_speed, R.drawable.ic_round_speed),
            Triple(SORT_HOST, R.string.connection_sort_host, R.drawable.ic_round_dns),
        )
        for ((value, title, icon) in sorts) {
            sortMenu.add(1, 100 + value, value, title).apply {
                setIcon(icon)
                isChecked = value == sort
                setOnMenuItemClickListener {
                    sort = value
                    it.isChecked = true
                    refreshNow()
                    true
                }
            }
        }
        sortMenu.setGroupCheckable(1, true, true)
        if (uid >= 0) {
            menu.add(0, 1, 1, R.string.create_rule).setIcon(R.drawable.ic_baseline_add_road_24).setOnMenuItemClickListener {
                startRouteWizard()
                true
            }
        }
        closeAllItem = menu.add(0, 2, 2, R.string.connection_close_all).apply {
            setIcon(R.drawable.ic_round_link_off)
            isVisible = !showClosed
        }.setOnMenuItemClickListener {
                val ids = adapter.rows.filter { it.info.isActive }.map { it.info.id }
                val service = connection.service
                runOnDefaultDispatcher {
                    ids.forEach {
                        try {
                            service?.closeConnection(it)
                        } catch (_: Exception) {
                        }
                    }
                    onMainDispatcher { refreshNow() }
                }
                true
            }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /** @param presetHost pre-checked host, from a long-pressed connection */
    private fun startRouteWizard(uid: Int = this.uid, presetHost: String? = null) {
        runOnDefaultDispatcher {
            PackageCache.awaitLoadSync()
            val packageName = ConnectionUtils.packageNameOf(uid)
            onMainDispatcher {
                if (isFinishing || isDestroyed) return@onMainDispatcher
                routeWizard?.dismiss()
                routeWizard = newRouteWizard(uid, packageName, null, presetHost).also { it.start(connection.service) }
            }
        }
    }

    private fun newRouteWizard(uid: Int, packageName: String?, state: Bundle?, presetHost: String? = null): RouteWizard {
        val pickProfile = { selectProfile.launch(Intent(this, ProfileSelectActivity::class.java)) }
        val onCreated = { count: Int, skipped: Int ->
            val message = RouteWizard.resultMessage(this, count, skipped)
            if (count > 0) ruleCreated(message) else snackbar(message).show()
        }
        val editor = { intent: Intent -> openEditor.launch(intent) }
        return if (state != null) {
            RouteWizard.fromState(this, state, pickProfile, onCreated, editor)
        } else {
            RouteWizard(this, uid, packageName, pickProfile, onCreated, editor, presetHost)
        }
    }

    private fun ruleCreated(message: String? = null) {
        if (SagerNet.started) {
            snackbar(message ?: getString(R.string.restart)).setAction(R.string.apply_now) {
                SagerNet.reloadService()
            }.show()
        } else if (message != null) {
            snackbar(message).show()
        }
    }

    private fun formatSize(bytes: Long) = FormatFileSizeCompat.formatFileSize(this, bytes, DataStore.useIECUnit)

    private fun formatDuration(info: ConnectionInfo): String {
        val end = if (info.isActive) System.currentTimeMillis() else info.end
        return DateUtils.formatElapsedTime(((end - info.start) / 1000).coerceAtLeast(0))
    }

    private fun showDetail(row: Row) {
        // the 链 row needs database lookups (chain hops, balancer members): resolve off the main thread
        lifecycleScope.launch {
            val resolver = OutboundNameResolver()
            val chain = withContext(Dispatchers.Default) {
                try {
                    resolver.chainOf(row.outbound)
                } catch (_: Exception) {
                    resolver.nameOf(row.outbound)
                }
            }
            if (!isFinishing && !isDestroyed) showDetail(row, resolver, chain)
        }
    }

    /** Laid out like the reference sheet: a status card, then 元数据 and 进程信息 cards. */
    private fun showDetail(row: Row, resolver: OutboundNameResolver, chain: String) {
        val info = row.info
        val detail = LayoutConnectionDetailBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this)
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        lateinit var card: LinearLayout

        fun section(title: Int?) {
            if (title != null) detail.container.addView(TextView(this).apply {
                setText(title)
                TextViewCompat.setTextAppearance(this, androidx.appcompat.R.style.TextAppearance_AppCompat_Subhead)
                setTextColor(getColorAttr(androidx.appcompat.R.attr.colorPrimary))
                setPadding(dp2px(4), dp2px(16), dp2px(4), dp2px(8))
            })
            card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp2px(20), dp2px(10), dp2px(20), dp2px(10))
            }
            detail.container.addView(MaterialCardView(this).apply {
                addView(card)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun item(label: Int, value: String, monospace: Boolean = false, color: Int? = null) {
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp2px(8), 0, dp2px(8))
                addView(TextView(this@ConnectionsActivity).apply {
                    setText(label)
                    TextViewCompat.setTextAppearance(this, androidx.appcompat.R.style.TextAppearance_AppCompat_Body1)
                    setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(TextView(this@ConnectionsActivity).apply {
                    text = value.ifEmpty { "-" }
                    setTextIsSelectable(true)
                    TextViewCompat.setTextAppearance(this, androidx.appcompat.R.style.TextAppearance_AppCompat_Body1)
                    if (monospace) typeface = android.graphics.Typeface.MONOSPACE
                    gravity = android.view.Gravity.END
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                    setTextColor(color ?: getColorAttr(android.R.attr.textColorPrimary))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp2px(24)
                })
            })
        }

        val outbound = row.outbound

        section(null)
        if (info.isActive) {
            item(R.string.connection_status, getString(R.string.traffic_active),
                color = getColorAttr(androidx.appcompat.R.attr.colorPrimary))
        } else {
            item(R.string.connection_status, getString(R.string.connection_closed),
                color = getColorAttr(androidx.appcompat.R.attr.colorError))
        }
        item(R.string.connection_created, dateFormat.format(Date(info.start)))
        if (!info.isActive && info.end > 0L) item(R.string.connection_ended, dateFormat.format(Date(info.end)))
        item(R.string.connection_duration, formatDuration(info))
        item(R.string.connection_uplink, formatSize(info.uplink))
        item(R.string.connection_downlink, formatSize(info.downlink))

        section(R.string.connection_metadata)
        item(R.string.connection_inbound, info.inbound, monospace = true)
        item(R.string.connection_inbound_type, "tun", monospace = true)
        item(R.string.connection_ip_version, if (info.source.startsWith("[")) "IPv6" else "IPv4")
        item(R.string.connection_network, info.network.uppercase())
        item(R.string.connection_source, info.source, monospace = true)
        item(R.string.connection_destination, info.destination, monospace = true)
        item(R.string.connection_domain, info.domain, monospace = true)
        item(R.string.connection_protocol, info.protocol)
        item(R.string.connection_outbound, resolver.nameOf(outbound))
        item(R.string.connection_outbound_type, resolver.typeOf(outbound))
        item(R.string.connection_chain, chain)

        section(R.string.connection_process_info)
        item(R.string.connection_uid, info.uid.toString(), monospace = true)
        item(R.string.connection_app, row.appLabel)
        item(R.string.connection_package, ConnectionUtils.packageNameOf(info.uid) ?: "", monospace = true)

        detail.actionCopy.setOnClickListener {
            SagerNet.trySetPrimaryClip(info.displayDestination)
            dialog.dismiss()
        }
        detail.actionClose.isVisible = info.isActive
        detail.actionClose.setOnClickListener {
            val service = connection.service
            runOnDefaultDispatcher {
                val closed = try {
                    service?.closeConnection(info.id) == true
                } catch (_: Exception) {
                    false
                }
                onMainDispatcher {
                    if (closed) snackbar(R.string.connection_close_done).show()
                    refreshNow()
                }
            }
            dialog.dismiss()
        }

        dialog.setContentView(detail.root)
        dialog.show()
    }

    private inner class ConnectionAdapter : RecyclerView.Adapter<ConnectionHolder>() {

        var rows: List<Row> = emptyList()

        init {
            setHasStableIds(true)
        }

        fun submit(list: List<Row>) {
            rows = list
            notifyDataSetChanged()
        }

        override fun getItemId(position: Int) = rows[position].info.id

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            ConnectionHolder(LayoutConnectionItemBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: ConnectionHolder, position: Int) {
            holder.bind(rows[position])
        }
    }

    private inner class ConnectionHolder(val binding: LayoutConnectionItemBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(row: Row) {
            val info = row.info
            binding.destination.text = info.network.uppercase() + " " + info.displayDestination
            binding.traffic.text = getString(
                R.string.connection_traffic,
                formatSize(row.uplinkSpeed), formatSize(info.uplink),
                formatSize(row.downlinkSpeed), formatSize(info.downlink),
            )
            val extra = ArrayList<String>()
            if (uid < 0) extra.add(row.appLabel)
            if (info.protocol.isNotEmpty()) extra.add(info.protocol)
            extra.add(formatDuration(info))
            binding.extra.text = extra.joinToString(" · ")
            binding.status.text = getString(if (info.isActive) R.string.traffic_active else R.string.connection_closed)
            binding.inbound.text = info.inbound
            binding.outbound.text = row.outbound.label
            binding.root.setOnClickListener { showDetail(row) }
            binding.root.setOnLongClickListener {
                // 创建路由 for this connection's app, with its host pre-checked
                val host = info.host
                if (host.isNotEmpty() && info.inbound != "dns-in") {
                    startRouteWizard(info.uid, host)
                    true
                } else false
            }

            val rowUid = info.uid
            if (icons.containsKey(rowUid)) {
                binding.icon.setImageDrawable(icons[rowUid])
            } else {
                binding.icon.setImageDrawable(null)
                if (!loadingIcons.add(rowUid)) return
                runOnDefaultDispatcher {
                    val icon = try {
                        val packageName = ConnectionUtils.packageNameOf(rowUid) ?: "android"
                        (PackageCache.installedApps[packageName] ?: PackageCache.installedApps["android"])
                            ?.loadIcon(packageManager)
                    } catch (_: Exception) {
                        null
                    }
                    onMainDispatcher {
                        icons[rowUid] = icon
                        adapter.notifyDataSetChanged()
                    }
                }
            }
        }
    }
}
