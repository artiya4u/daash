// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash.aa

import cx.exc.daash.NextTurn
import cx.exc.daash.aa.proto.NavigationStatus

/**
 * Navigation-status channel (ID_NAV), only advertised when [NextTurn.enabled]. Android Auto sends
 * the next manoeuvre + distance here for an instrument cluster; it feeds the dashboard ([NextTurn]).
 *
 * Two generations of the protocol exist and AA may use either:
 *  - old: NEXTTURNDETAILS (manoeuvre + side + roundabout exit) + NEXTTURNDISTANCEANDTIME
 *  - new: INSTRUMENT_CLUSTER_NAVIGATION_STATE (steps) + ..._CURRENT_POSITION (distance to step)
 */
internal class AapControlNav : AapControl {

    private val seenTypes = HashSet<Int>()

    override fun execute(message: AapMessage): Int {
        // First message of each kind goes to the log: tells which protocol generation AA uses.
        if (seenTypes.add(message.type)) cx.exc.daash.LogBus.log("[NAV] first message type ${message.type}")
        try {
            when (message.type) {
                NavigationStatus.MsgType.INSTRUMENT_CLUSTER_START_VALUE -> NextTurn.onNavActive(true)
                NavigationStatus.MsgType.INSTRUMENT_CLUSTER_STOP_VALUE -> NextTurn.onNavActive(false)
                NavigationStatus.MsgType.INSTRUMENT_CLUSTER_NAVIGATION_STATUS_VALUE -> {
                    val s = message.parse(NavigationStatus.NavigationClusterStatus.newBuilder()).build()
                    // Another way is being worked out: the route is still on.
                    if (s.status == NavigationStatus.NavigationClusterStatus.NavigationStatusEnum.REROUTING) return 0
                    NextTurn.onNavActive(s.status == NavigationStatus.NavigationClusterStatus.NavigationStatusEnum.ACTIVE)
                }
                NavigationStatus.MsgType.NEXTTURNDETAILS_VALUE -> {
                    val d = message.parse(NavigationStatus.NextTurnDetail.newBuilder()).build()
                    NextTurn.onManeuver(fromOld(d), if (d.hasTurnNumber()) d.turnNumber else 0, d.road)
                }
                NavigationStatus.MsgType.NEXTTURNDISTANCEANDTIME_VALUE -> {
                    val e = message.parse(NavigationStatus.NextTurnDistanceEvent.newBuilder()).build()
                    NextTurn.onDistance(e.distanceMeters)
                }
                NavigationStatus.MsgType.INSTRUMENT_CLUSTER_NAVIGATION_STATE_VALUE -> {
                    val st = message.parse(NavigationStatus.NavigationState.newBuilder()).build()
                    NextTurn.onDestination(st.destinationsList.joinToString("|") { it.address }, st.destinationsList.lastOrNull()?.address.orEmpty())
                    st.stepsList.lastOrNull()?.takeIf { fromNew(it.maneuver.type) == NextTurn.Kind.DESTINATION }?.let { last ->
                        NextTurn.onDestinationNamed(listOf(last.road.name) + last.cue.alternateTextList)
                    }
                    val step = st.stepsList.firstOrNull()
                    if (step == null) {
                        NextTurn.onManeuver(NextTurn.Kind.NONE, 0, "")
                    } else {
                        val m = step.maneuver
                        NextTurn.onManeuver(
                            fromNew(m.type),
                            if (m.hasRoundaboutExitNumber()) m.roundaboutExitNumber else 0,
                            if (step.hasRoad()) step.road.name else "",
                        )
                    }
                }
                NavigationStatus.MsgType.INSTRUMENT_CLUSTER_NAVIGATION_CURRENT_POSITION_VALUE -> {
                    val p = message.parse(NavigationStatus.NavigationCurrentPosition.newBuilder()).build()
                    p.destinationDistancesList.lastOrNull()?.takeIf { it.hasDistance() }?.let { NextTurn.onToGo(it.distance.meters, p.destinationDistancesCount) }
                    if (p.hasStepDistance()) {
                        val sd = p.stepDistance
                        if (sd.hasDistance()) NextTurn.onDistance(sd.distance.meters)
                    }
                }
                else -> AaLog.i("NAV: unhandled msg type %d", message.type)
            }
        } catch (e: Exception) {
            AaLog.e("NAV: parse failed for type ${message.type}: ${e.message}")
        }
        return 0
    }

    private fun fromOld(d: NavigationStatus.NextTurnDetail): NextTurn.Kind {
        val left = d.side == NavigationStatus.NextTurnDetail.Side.LEFT
        val right = d.side == NavigationStatus.NextTurnDetail.Side.RIGHT
        fun lr(slight: Boolean) = when {
            left -> if (slight) NextTurn.Kind.SLIGHT_LEFT else NextTurn.Kind.LEFT
            right -> if (slight) NextTurn.Kind.SLIGHT_RIGHT else NextTurn.Kind.RIGHT
            else -> NextTurn.Kind.NONE
        }
        return when (d.nextTurn) {
            NavigationStatus.NextTurnDetail.NextEvent.TURN,
            NavigationStatus.NextTurnDetail.NextEvent.SHARP_TURN -> lr(false)
            NavigationStatus.NextTurnDetail.NextEvent.SLIGHT_TURN,
            NavigationStatus.NextTurnDetail.NextEvent.ON_RAMP,
            NavigationStatus.NextTurnDetail.NextEvent.OFFRAMP,
            NavigationStatus.NextTurnDetail.NextEvent.FORK,
            NavigationStatus.NextTurnDetail.NextEvent.MERGE -> lr(true)
            NavigationStatus.NextTurnDetail.NextEvent.U_TURN -> if (right) NextTurn.Kind.UTURN_RIGHT else NextTurn.Kind.UTURN
            NavigationStatus.NextTurnDetail.NextEvent.ROUNDABOUT_ENTER,
            NavigationStatus.NextTurnDetail.NextEvent.ROUNDABOUT_ENTER_AND_EXIT -> NextTurn.Kind.ROUNDABOUT
            NavigationStatus.NextTurnDetail.NextEvent.DESTINATION -> NextTurn.Kind.DESTINATION
            else -> NextTurn.Kind.NONE // straight, depart, name change, roundabout exit, ferries
        }
    }

    private fun fromNew(t: NavigationStatus.NavigationManeuver.NavigationType): NextTurn.Kind {
        val n = t.name
        return when {
            n.startsWith("ROUNDABOUT_ENTER") -> NextTurn.Kind.ROUNDABOUT
            n.startsWith("U_TURN") -> if (n.endsWith("_RIGHT")) NextTurn.Kind.UTURN_RIGHT else NextTurn.Kind.UTURN
            n.startsWith("DESTINATION") -> NextTurn.Kind.DESTINATION
            n.startsWith("TURN_SLIGHT") || n.startsWith("KEEP") || n.startsWith("ON_RAMP") ||
                n.startsWith("OFF_RAMP") || n.startsWith("FORK") || n.startsWith("MERGE") ->
                when {
                    n.endsWith("_LEFT") -> NextTurn.Kind.SLIGHT_LEFT
                    n.endsWith("_RIGHT") -> NextTurn.Kind.SLIGHT_RIGHT
                    else -> NextTurn.Kind.NONE
                }
            n.startsWith("TURN_") -> when {
                n.endsWith("_LEFT") -> NextTurn.Kind.LEFT
                n.endsWith("_RIGHT") -> NextTurn.Kind.RIGHT
                else -> NextTurn.Kind.NONE
            }
            else -> NextTurn.Kind.NONE
        }
    }
}
