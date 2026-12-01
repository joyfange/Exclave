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

import android.os.RemoteException
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.AppStats
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.utils.PackageCache

/**
 * Round 21: one row of the 活动 / 统计 lists, with the app's name worked out in the background.
 *
 * The rows used to be rebound all at once (notifyDataSetChanged) on every stats update (1.5 s), and
 * each bind loaded the package list (on first use, seconds on the main thread), the app label and the
 * app icon again: entering 流量 took seconds and scrolling it stuttered.
 */
data class TrafficRow(
    val stats: AppStats,
    val packageName: String?,
    val label: String,
    val routeSummary: String? = null,
)

/** Builds the rows off the main thread: loads the package list, labels and icons once. */
fun buildTrafficRows(list: List<AppStats>, routeSummaries: Map<Int, String> = emptyMap()): List<TrafficRow> {
    PackageCache.awaitLoadSync()
    return list.map { stats ->
        val packageName = when (stats.uid) {
            1000 -> "android"
            else -> PackageCache.uidMap[stats.uid]?.firstOrNull()
        }
        val label = packageName?.let { PackageCache.loadLabel(it) } ?: "UID ${stats.uid}"
        // warm the icon cache, so binding the row never asks the package manager
        PackageCache.loadIcon(packageName ?: "android")
        TrafficRow(stats, packageName, label, routeSummaries[stats.uid])
    }
}

/** Only the rows whose numbers changed are rebound; the order follows the new list. */
class TrafficRowDiff(private val old: List<TrafficRow>, private val new: List<TrafficRow>) : DiffUtil.Callback() {
    override fun getOldListSize() = old.size
    override fun getNewListSize() = new.size
    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
        old[oldItemPosition].stats.uid == new[newItemPosition].stats.uid

    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) =
        old[oldItemPosition] == new[newItemPosition]

    // a changed row is updated in place (no cross-fade of the whole card every 1.5 s)
    override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any = PAYLOAD_TRAFFIC

    companion object {
        const val PAYLOAD_TRAFFIC = "traffic"
    }
}

/** Sets the app icon from the cache; loads it in the background the first time. */
fun bindTrafficIcon(icon: ImageView, packageName: String?) {
    val key = packageName ?: "android"
    if (icon.tag == key && icon.drawable != null) return
    icon.tag = key
    val cached = PackageCache.cachedIcon(key)
    if (cached != null) {
        icon.setImageDrawable(cached)
        return
    }
    icon.setImageDrawable(null)
    runOnDefaultDispatcher {
        val loaded = PackageCache.loadIcon(key) ?: return@runOnDefaultDispatcher
        onMainDispatcher {
            if (icon.tag == key) icon.setImageDrawable(loaded)
        }
    }
}

/** List setup shared by 活动 and 统计: rows are updated in place. */
fun RecyclerView.useInPlaceTrafficUpdates() {
    (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
}

/**
 * The text of the empty 活动 / 统计 page, or "" while it is not known yet (service still binding, the
 * first stats on the way). Round 21: a page shown before the service was bound said
 * 应用流量统计已禁用 and kept saying it (e.g. 流量 restored in a MIUI small window).
 */
fun Fragment.trafficEmptyText(parent: TrafficFragment, filteredOut: Boolean): String {
    if (filteredOut) return getString(R.string.traffic_search_empty)
    if (!SagerNet.started || DataStore.serviceMode != Key.MODE_VPN) return getString(R.string.traffic_holder)
    val service = (activity as? MainActivity)?.connection?.service ?: return ""
    val enabled = try {
        service.trafficStatsEnabled
    } catch (_: RemoteException) {
        return ""
    } catch (_: Exception) {
        return ""
    }
    if (!enabled) return getString(R.string.app_statistics_disabled)
    if (!parent.statsReceived) return ""
    return getString(R.string.no_statistics)
}

fun showTrafficEmpty(holder: TextView, list: RecyclerView, text: String?) {
    if (text == null) {
        holder.isVisible = false
        list.isVisible = true
    } else {
        holder.isVisible = true
        holder.text = text
        list.isVisible = false
    }
}
