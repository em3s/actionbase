package reactor.blockhound

/** The fixtures install BlockHound for the HBase mock. Here it does nothing. */
object BlockHound {
    @JvmStatic
    fun builder() = Builder()

    class Builder {
        fun allowBlockingCallsInside(
            owner: String,
            method: String,
        ) = apply { check(owner.isNotEmpty() && method.isNotEmpty()) }

        fun install() = Unit
    }
}
