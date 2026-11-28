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

package io.nekohasekai.sagernet.aidl

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class ConnectionInfo(
    var id: Long,
    var uid: Int,
    var network: String,
    var inbound: String,
    var source: String,
    var destination: String,
    var domain: String,
    var protocol: String,
    var outbound: String,
    var start: Long,
    var end: Long,
    var uplink: Long,
    var downlink: Long,
) : Parcelable {

    val isActive get() = end == 0L

    /** Destination host shown to the user: the sniffed/routed domain when known. */
    val host: String
        get() = domain.ifEmpty { destination.substringBeforeLast(":").removePrefix("[").removeSuffix("]") }

    val port: String
        get() = destination.substringAfterLast(":", "")

    val displayDestination: String
        get() = if (domain.isNotEmpty()) {
            if (port.isNotEmpty()) "$domain:$port" else domain
        } else destination

}
