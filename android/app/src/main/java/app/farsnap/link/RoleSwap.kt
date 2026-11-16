package app.farsnap.link

/**
 * Hands a live pairing from one role's screen to the other's when the phones swap roles
 * (docs/PROTOCOL.md §5, Role swap). The network the link runs on travels too: the Wi-Fi Direct group
 * this phone hosts, or the one it joined, stays up while the screens change, so the phones reconnect
 * the other way round without a QR code.
 */
object RoleSwap {
    class Handoff(
        /** Becoming the camera: the one-time code the other phone will connect with. */
        val code: String? = null,
        /** Becoming the remote: where the other phone (now the camera) listens. */
        val target: PairingInfo? = null,
        /** The other phone, for "Waiting for …" while it reconnects the other way round. */
        val peerName: String? = null,
        val group: WifiDirectHost? = null,
        val groupInfo: WifiDirectHost.Group? = null,
        val wifi: WifiJoin? = null,
    ) {
        fun release() {
            group?.stop()
            wifi?.release()
        }
    }

    @Volatile private var pending: Handoff? = null

    /** Called by the screen that is leaving its role, just before it navigates away. */
    fun hand(handoff: Handoff) {
        pending?.release()
        pending = handoff
    }

    /** Called by the new role's view model when it's created; null when the user just picked a role. */
    fun take(): Handoff? = pending.also { pending = null }
}
