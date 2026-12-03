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
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.databinding.LayoutTrafficItemBinding
import io.nekohasekai.sagernet.databinding.LayoutTrafficListBinding
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.utils.FormatFileSizeCompat
import kotlinx.coroutines.sync.withLock

class StatsFragment : Fragment(R.layout.layout_traffic_list) {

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
        // round 21: updates are skipped while the 活动 tab is the one on screen
        val parent = parentFragment as? TrafficFragment ?: return
        val last = parent.lastStats
        runOnDefaultDispatcher { emitStats(last) }
    }

    private val emitLock = kotlinx.coroutines.sync.Mutex()

    fun emitStats(statsList: List<AppStats>) {
        // round 21: no database query every 1.5 s for the tab that is not on screen
        if (!isResumed && adapter.data.isNotEmpty()) return
        runOnDefaultDispatcher {
            emitLock.withLock { emitStatsLocked(statsList) }
        }
    }

    private suspend fun emitStatsLocked(statsList: List<AppStats>) {
        var data = statsList.associate { it.uid to it.copy() }.toMutableMap()
        for (stats in SagerDatabase.statsDao.all()) {
            if (data.containsKey(stats.uid)) {
                data[stats.uid]!! += stats
            } else {
                data[stats.uid] = stats.toStats()
            }
        }
        val parent = parentFragment as? TrafficFragment ?: return
        val unfilteredEmpty = data.isEmpty()
        if (parent.query.isNotEmpty()) data = data.filterKeys { parent.matches(it) }.toMutableMap()
        for (stats in data.values) {
            stats.tcpConnectionsTotal += stats.tcpConnections
            stats.udpConnectionsTotal += stats.udpConnections
            stats.uplinkTotal += stats.uplink
            stats.downlinkTotal += stats.downlink
        }
        if (data.isEmpty()) {
            onMainDispatcher {
                // stats computed in the background can arrive after the page was left
                if (!isAdded || view == null) return@onMainDispatcher
                showTrafficEmpty(binding.holder, binding.trafficList, trafficEmptyText(parent, !unfilteredEmpty))
                adapter.submit(emptyList())
            }
            return
        }
        val sorted = data.values.sortedWith { a, b ->
            val dataA = a.uplinkTotal + a.downlinkTotal
            val dataB = b.uplinkTotal + b.downlinkTotal
            if (dataA != dataB) {
                dataB.compareTo(dataA)
            } else {
                val connA = a.tcpConnectionsTotal + a.udpConnectionsTotal
                val connB = b.tcpConnectionsTotal + b.udpConnectionsTotal
                if (connA != connB) {
                    connB.compareTo(connA)
                } else {
                    b.uid.compareTo(a.uid)
                }
            }
        }
        val rows = buildTrafficRows(sorted)
        val old = adapter.data
        val diff = DiffUtil.calculateDiff(TrafficRowDiff(old, rows))
        onMainDispatcher {
            if (!isAdded || view == null) return@onMainDispatcher
            showTrafficEmpty(binding.holder, binding.trafficList, null)
            if (adapter.data === old) adapter.apply(rows, diff) else adapter.submit(rows)
        }
    }

    inner class ActiveAdapter : RecyclerView.Adapter<ActiveViewHolder>() {

        init {
            setHasStableIds(true)
        }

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

            binding.label.text = row.label
            binding.desc.text = packageName?.let {
                "$packageName (${stats.uid})"
            } ?: "UID ${stats.uid} (${stats.uid})"
            binding.tcpConnections.text = resources.getQuantityString(
                R.plurals.tcp_connections, stats.tcpConnectionsTotal, stats.tcpConnectionsTotal
            )
            binding.udpConnections.text = resources.getQuantityString(
                R.plurals.udp_connections, stats.udpConnectionsTotal, stats.udpConnectionsTotal
            )
            binding.trafficUplink.text = getString(
                R.string.traffic_uplink_total,
                FormatFileSizeCompat.formatFileSize(requireContext(), stats.uplinkTotal, DataStore.useIECUnit),
            )
            binding.trafficDownlink.text = getString(
                R.string.traffic_downlink_total,
                FormatFileSizeCompat.formatFileSize(requireContext(), stats.downlinkTotal, DataStore.useIECUnit),
            )
            bindTrafficIcon(binding.icon, packageName)
        }
    }

}
