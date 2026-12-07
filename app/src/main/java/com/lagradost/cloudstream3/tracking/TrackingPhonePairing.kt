package com.lagradost.cloudstream3.tracking

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.lagradost.cloudstream3.BuildConfig
import qrcode.QRCode
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicBoolean

/** Local, temporary phone-assisted setup. The provider continues OAuth on the TV. */
class TrackingPhonePairing private constructor(private val context: Context, private val listener: Listener, private val closedListener: ClosedListener) : AutoCloseable, DefaultLifecycleObserver {
    fun interface Listener {
        fun onClient(pairing: TrackingPhonePairing, clientId: String)
    }
    fun interface ClosedListener {
        fun onClosed(pairing: TrackingPhonePairing)
    }

    private val main = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    @Volatile private var server: PairingHttpServer? = null
    private var dialog: AlertDialog? = null
    private var status: TextView? = null
    private val timeout = Runnable { close() }

    fun isCancelled(): Boolean = cancelled.get()

    private fun begin() {
        val dp = context.resources.displayMetrics.density
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        }
        val image = ImageView(context).apply {
            contentDescription = "QR code for Trakt setup"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val size = (240 * dp).toInt()
        view.addView(image, LinearLayout.LayoutParams(size, size))
        val message = TextView(context).apply { text = "Preparing phone setup..."; gravity = Gravity.CENTER }
        status = message
        view.addView(message, LinearLayout.LayoutParams(-1, -2))
        dialog = AlertDialog.Builder(context).setTitle("Connect Trakt with your phone")
            .setView(view).setNegativeButton(android.R.string.cancel, null).create().apply {
                setOnDismissListener { close() }
                show()
            }
        (context as? LifecycleOwner)?.lifecycle?.addObserver(this)
        main.postDelayed(timeout, 15 * 60_000L)
        Thread({
            try {
                val address = localAddress(context) ?: error("No local Wi-Fi or Ethernet address")
                val emulatorDebug = BuildConfig.DEBUG && Build.HARDWARE in setOf("ranchu", "goldfish")
                val local = PairingHttpServer(address, allowDebugLoopback = emulatorDebug) { id ->
                    main.post {
                        if (!isCancelled()) {
                            status?.text = "Requesting your Trakt activation code..."
                            runCatching { listener.onClient(this, id) }
                                .onFailure { retry("Unable to start authorization.") }
                        }
                    }
                }
                server = local
                if (isCancelled()) { local.close(); return@Thread }
                val bitmap = QRCode.ofRoundedSquares().withColor(Color.BLACK).withBackgroundColor(Color.WHITE)
                    .build(local.url).render().nativeImage() as Bitmap
                main.post {
                    if (!isCancelled()) {
                        image.setImageBitmap(bitmap)
                        message.text = "Scan with your phone on the same trusted Wi-Fi or Ethernet network.\nEnter your Client ID and continue on Trakt.\n\n${local.url}" +
                            (local.debugLoopbackUrl?.let { "\n\nEmulator debug (host port forwarding required):\n$it" } ?: "")
                    }
                }
                local.serve()
            } catch (_: Exception) {
                server?.close()
                main.post {
                    if (!isCancelled()) {
                        image.visibility = android.view.View.GONE
                        message.text = "Phone setup unavailable. Connect the TV and phone to the same local network, or cancel and enter your Client ID manually."
                    }
                }
            }
        }, "next-tracking-pairing").apply { isDaemon = true; start() }
    }

    fun showActivation(code: String, url: String) {
        if (isCancelled()) return
        server?.activation(code, url)
        main.post { if (!isCancelled()) status?.text = "Continue on your phone.\nActivation code: $code\n\nWaiting for Trakt authorization..." }
    }

    fun retry(message: String) {
        if (isCancelled()) return
        server?.retry(message)
        main.post { if (!isCancelled()) status?.text = "$message\nScan the QR code again or retry on your phone." }
    }

    override fun onStop(owner: LifecycleOwner) = close()
    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        if (!cancelled.compareAndSet(false, true)) return
        server?.close()
        main.removeCallbacks(timeout)
        main.post {
            (context as? LifecycleOwner)?.lifecycle?.removeObserver(this)
            dialog?.dismiss()
            dialog = null
            status = null
            closedListener.onClosed(this)
        }
    }

    companion object {
        @JvmStatic fun start(context: Context, listener: Listener, closedListener: ClosedListener): TrackingPhonePairing {
            check(Looper.myLooper() == Looper.getMainLooper())
            require(context is Activity && !context.isFinishing && !context.isDestroyed)
            return TrackingPhonePairing(context, listener, closedListener).apply { begin() }
        }

        private fun localAddress(context: Context): Inet4Address? {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            return (listOfNotNull(manager.activeNetwork) + manager.allNetworks.toList()).distinct().asSequence().mapNotNull { network ->
                val capabilities = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return@mapNotNull null
                manager.getLinkProperties(network)?.linkAddresses?.map { it.address }
                    ?.filterIsInstance<Inet4Address>()?.firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
            }.firstOrNull()
        }
    }
}
