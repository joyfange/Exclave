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

import io.nekohasekai.sagernet.widget.showWithIcons
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.AppStats
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutTrafficItemBinding
import io.nekohasekai.sagernet.databinding.LayoutTrafficListBinding
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.utils.FormatFileSizeCompat
import kotlinx.coroutines.sync.withLock

class ActiveFragment : Fragment(R.layout.layout_traffic_list) {

    lateinit var binding: LayoutTrafficListBinding
    lateinit var adapter: ActiveAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        ViewCompat.setOnApplyWindowInsetsListener(view.findViewById(R.id.holder)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                bottom = bars.bottom + dp2px(108),
            )
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(view.findViewById(R.id.traffic_list)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            // while the keyboard is up (search) the bottom bar is hidden and the list ends above the keyboard
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            v.updatePadding(
                left = bars.left + dp2px(12),
                right = bars.right + dp2px(12),
                bottom = maxOf(bars.bottom + dp2px(108), ime + dp2px(8)),
            )
            insets
        }
        binding = LayoutTrafficListBinding.bind(view)
        adapter = ActiveAdapter()
        binding.trafficList.layoutManager = FixedLinearLayoutManager(binding.trafficList)
        binding.trafficList.adapter = adapter
        binding.trafficList.useInPlaceTrafficUpdates()
        // round 21: nothing (not 暂无数据) until the first stats arrive; the last stats at once if any
        showTrafficEmpty(binding.holder, binding.trafficList, "")
        val parent = parentFragment as TrafficFragment
        parent.listeners.add(statsListener)
        val last = parent.lastStats
        runOnDefaultDispatcher { emitStats(last) }
    }

    // one instance, so that the same listener is removed again when the view goes away
    private val statsListener: (List<AppStats>) -> Unit = { emitStats(it) }

    override fun onDestroyView() {
        (parentFragment as? TrafficFragment)?.listeners?.remove(statsListener)
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        // round 21: updates are skipped while the 统计 tab is the one on screen
        val parent = parentFragment as? TrafficFragment ?: return
        val last = parent.lastStats
        runOnDefaultDispatcher { emitStats(last) }
    }

    /** serializes the background work of one update after another (they arrive every 1.5 s) */
    private val emitLock = kotlinx.coroutines.sync.Mutex()

    /** runs off the main thread */
    fun emitStats(allStats: List<AppStats>) {
        // round 21: the tab next to the shown one does nothing (it is refreshed in onResume)
        if (!isResumed && adapter.data.isNotEmpty()) return
        runOnDefaultDispatcher {
            emitLock.withLock { emitStatsLocked(allStats) }
        }
    }

    private suspend fun emitStatsLocked(allStats: List<AppStats>) {
        val parent = parentFragment as? TrafficFragment ?: return
        val statsList = if (parent.query.isEmpty()) allStats else allStats.filter { parent.matches(it.uid) }
        if (statsList.isEmpty()) {
            onMainDispatcher {
                // stats computed in the background can arrive after the page was left
                if (!isAdded || view == null) return@onMainDispatcher
                showTrafficEmpty(binding.holder, binding.trafficList, trafficEmptyText(parent, allStats.isNotEmpty()))
                adapter.submit(emptyList())
            }
            return
        }
        val now = System.currentTimeMillis() / 1000
        val shown = statsList.filter { it.deactivateAt == 0 || now - it.deactivateAt < 5 }
        val routeSummaries = loadRouteSummaries(shown)
        val sorted = shown
            .toSortedSet { a, b ->
                val dataA = a.uplink + a.downlink
                val dataB = b.uplink + b.downlink
                if (dataA != dataB) {
                    dataB.compareTo(dataA)
                } else {
                    val connA = a.tcpConnections + a.udpConnections
                    val connB = b.tcpConnections + b.udpConnections
                    if (connA != connB) {
                        connB.compareTo(connA)
                    } else {
                        b.uid.compareTo(a.uid)
                    }
                }
            }
            .toList()
        val rows = buildTrafficRows(sorted, routeSummaries)
        val old = adapter.data
        val diff = DiffUtil.calculateDiff(TrafficRowDiff(old, rows))
        onMainDispatcher {
            if (!isAdded || view == null) return@onMainDispatcher
            showTrafficEmpty(binding.holder, binding.trafficList, null)
            // the list may have changed meanwhile (an empty update): diff again on the main thread then
            if (adapter.data === old) adapter.apply(rows, diff) else adapter.submit(rows)
        }
    }

    private var lastRouteSummaries: Map<Int, String> = emptyMap()

    /** uid -> "代理 · node / 直连", from the active connections (or the latest closed ones). */
    private fun loadRouteSummaries(shown: List<AppStats>): Map<Int, String> {
        // the 统计 tab next to this one also receives the stats; skip the connection query while
        // this tab is not the one on screen
        if (!isResumed) return lastRouteSummaries
        val service = (activity as? MainActivity)?.connection?.service ?: return emptyMap()
        val connections = try {
            val active = service.getConnections(-1, true, false)?.data ?: return emptyMap()
            val activeUids = active.mapTo(HashSet()) { it.uid }
            // closed connections are only needed for apps that just went idle
            if (shown.all { it.uid in activeUids }) active
            else active + (service.getConnections(-1, false, true)?.data ?: emptyList())
        } catch (e: Exception) {
            return emptyMap()
        }
        val outboundResolver = OutboundNameResolver()
        return connections.groupBy { it.uid }.mapValues { (_, list) ->
            val active = list.filter { it.isActive }
            outboundResolver.summarize(active.ifEmpty { list.sortedByDescending { it.end }.take(10) })
        }.filterValues { it.isNotEmpty() }.also { lastRouteSummaries = it }
    }

    inner class ActiveAdapter : RecyclerView.Adapter<ActiveViewHolder>() {

        init {
            setHasStableIds(true)
        }

        /** replaced on the main thread only */
        @Volatile
        var data: List<TrafficRow> = emptyList()
            private set

        fun apply(rows: List<TrafficRow>, diff: DiffUtil.DiffResult) {
            data = rows
            diff.dispatchUpdatesTo(this)
        }

        fun submit(rows: List<TrafficRow>) {
            val old = data
            if (old.isEmpty() && rows.isEmpty()) return
            data = rows
            DiffUtil.calculateDiff(TrafficRowDiff(old, rows)).dispatchUpdatesTo(this)
        }

        override fun getItemId(position: Int): Long {
            return data[position].stats.uid.toLong()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ActiveViewHolder {
            return ActiveViewHolder(
                LayoutTrafficItemBinding.inflate(layoutInflater, parent, false)
            )
        }

        override fun onBindViewHolder(holder: ActiveViewHolder, position: Int) {
            holder.bind(data[position])
        }

        override fun getItemCount(): Int {
            return data.size
        }
    }

    inner class ActiveViewHolder(val binding: LayoutTrafficItemBinding) : RecyclerView.ViewHolder(
        binding.root
    ) {

        private var row: TrafficRow? = null

        init {
            binding.root.setOnClickListener {
                val stats = row?.stats ?: return@setOnClickListener
                startActivity(Intent(requireContext(), ConnectionsActivity::class.java).apply {
                    putExtra(ConnectionsActivity.EXTRA_UID, stats.uid)
                })
            }
            binding.menu.setOnClickListener {
                val row = row ?: return@setOnClickListener
                val popup = PopupMenu(requireContext(), it)
                popup.menuInflater.inflate(R.menu.traffic_item_menu, popup.menu)
                popup.setOnMenuItemClickListener(
                    (requireParentFragment() as TrafficFragment).ItemMenuListener(row.stats, row.packageName)
                )
                popup.showWithIcons(it)
            }
        }

        fun bind(row: TrafficRow) {
            this.row = row
            val stats = row.stats
            val packageName = row.packageName

            binding.routeSummary.isVisible = !row.routeSummary.isNullOrEmpty()
            binding.routeSummary.text = row.routeSummary

            binding.label.text = row.label
            binding.desc.text = packageName?.let {
                "$packageName (${stats.uid})"
            } ?: "UID ${stats.uid} (${stats.uid})"
            binding.tcpConnections.text = resources.getQuantityString(R.plurals.tcp_connections, stats.tcpConnections, stats.tcpConnections)
            binding.udpConnections.text = resources.getQuantityString(R.plurals.udp_connections, stats.udpConnections, stats.udpConnections)
            binding.trafficUplink.text = getString(
                R.string.traffic_uplink,
                FormatFileSizeCompat.formatFileSize(requireContext(), stats.uplinkTotal, DataStore.useIECUnit),
                FormatFileSizeCompat.formatFileSize(requireContext(), stats.uplink, DataStore.useIECUnit)
            )
            binding.trafficDownlink.text = getString(
                R.string.traffic_downlink,
                FormatFileSizeCompat.formatFileSize(requireContext(), stats.downlinkTotal, DataStore.useIECUnit),
                FormatFileSizeCompat.formatFileSize(requireContext(), stats.downlink, DataStore.useIECUnit)
            )
            bindTrafficIcon(binding.icon, packageName)
        }

    }

}
