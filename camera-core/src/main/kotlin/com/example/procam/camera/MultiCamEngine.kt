package com.example.procam.camera

enum class RemoteCommand {
    PING,
    START_RECORD,
    STOP_RECORD,
    TAKE_PHOTO,
    SET_MODE_PHOTO,
    SET_MODE_VIDEO,
    SWITCH_CAMERA,
    SYNC_START,
    SYNC_STOP,
}

data class RemotePacket(
    val token: String,
    val command: RemoteCommand,
    val argument: String? = null,
    val timestampMs: Long = 0L,
)

/** Compact, dependency-free line protocol for LAN phone-to-phone remote control. */
object RemoteProtocol {
    fun encode(packet: RemotePacket): String = buildString {
        append(packet.token.replace("|", ""))
        append('|')
        append(packet.command.name)
        append('|')
        append(packet.timestampMs)
        append('|')
        append(packet.argument.orEmpty().replace("|", "").replace("\n", ""))
    }

    fun decode(line: String): RemotePacket? {
        val parts = line.trim().split("|", limit = 4)
        if (parts.size < 3) return null
        val cmd = RemoteCommand.entries.firstOrNull { it.name == parts[1] } ?: return null
        val ts = parts[2].toLongOrNull() ?: return null
        val arg = parts.getOrNull(3)?.takeIf { it.isNotEmpty() }
        return RemotePacket(parts[0], cmd, arg, ts)
    }

    fun authorize(packet: RemotePacket, expectedToken: String): Boolean =
        expectedToken.isNotBlank() && packet.token == expectedToken
}

data class ClockSyncSample(
    val offsetMs: Long,
    val roundTripMs: Long,
)

/**
 * NTP-style clock offset estimation and future-scheduled synchronized start coordinator
 * for multi-camera recording across two or more phones.
 */
class MultiCamSyncEngine {
    var estimatedOffsetMs: Long = 0L
        private set
    var bestRoundTripMs: Long = Long.MAX_VALUE
        private set
    var scheduledStartLocalMs: Long? = null
        private set

    /**
     * Updates clock offset from a single ping/pong exchange:
     * t0 = client send, t1 = server receive, t2 = server send, t3 = client receive.
     */
    fun recordSyncSample(t0: Long, t1: Long, t2: Long, t3: Long): ClockSyncSample {
        val rtt = ((t3 - t0) - (t2 - t1)).coerceAtLeast(0L)
        val offset = ((t1 - t0) + (t2 - t3)) / 2L
        if (rtt <= bestRoundTripMs) {
            bestRoundTripMs = rtt
            estimatedOffsetMs = offset
        }
        return ClockSyncSample(offsetMs = offset, roundTripMs = rtt)
    }

    /** Schedules a synchronized start using the master clock timestamp + lead time. */
    fun scheduleFromMaster(masterStartMs: Long, nowLocalMs: Long, minLeadMs: Long = 100L): Long? {
        val targetLocal = masterStartMs - estimatedOffsetMs
        if (targetLocal - nowLocalMs < minLeadMs) return null
        scheduledStartLocalMs = targetLocal
        return targetLocal
    }

    fun shouldFireNow(nowLocalMs: Long): Boolean {
        val target = scheduledStartLocalMs ?: return false
        if (nowLocalMs >= target) {
            scheduledStartLocalMs = null
            return true
        }
        return false
    }

    fun cancelSchedule() { scheduledStartLocalMs = null }

    fun reset() {
        estimatedOffsetMs = 0L
        bestRoundTripMs = Long.MAX_VALUE
        scheduledStartLocalMs = null
    }
}
