package com.netplay.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/** Tiny HTTP receiver. Phone app sends:  POST/GET http://TV_IP:8765/cast?url=<media url>&title=<name>
 *  (or JSON body {"url":"...","title":"..."}). Also advertises _netplay._tcp for auto-discovery. */
object CastServer {
    const val PORT = 8765
    private var started = false

    fun localIp(): String {
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) for (a in ni.inetAddresses)
                if (!a.isLoopbackAddress && a is Inet4Address && a.isSiteLocalAddress) return a.hostAddress ?: ""
        } catch (_: Exception) {}
        return "unknown"
    }

    fun start(ctx: Context) {
        if (started) return
        started = true
        Thread {
            try {
                val ss = ServerSocket(PORT)
                register(ctx)
                while (true) { val s = ss.accept(); Thread { handle(ctx, s) }.start() }
            } catch (_: Exception) { started = false }
        }.apply { isDaemon = true }.start()
    }

    private fun register(ctx: Context) {
        try {
            val info = NsdServiceInfo().apply { serviceName = "NetPlay"; serviceType = "_netplay._tcp."; port = PORT }
            (ctx.getSystemService(Context.NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD,
                object : NsdManager.RegistrationListener {
                    override fun onRegistrationFailed(i: NsdServiceInfo?, e: Int) {}
                    override fun onUnregistrationFailed(i: NsdServiceInfo?, e: Int) {}
                    override fun onServiceRegistered(i: NsdServiceInfo?) {}
                    override fun onServiceUnregistered(i: NsdServiceInfo?) {}
                })
        } catch (_: Exception) {}
    }

    private fun handle(ctx: Context, s: Socket) {
        s.use {
            val br = BufferedReader(InputStreamReader(s.getInputStream()))
            val first = br.readLine() ?: return
            var len = 0
            while (true) {
                val l = br.readLine()
                if (l.isNullOrEmpty()) break
                if (l.startsWith("Content-Length", true)) len = l.substringAfter(":").trim().toIntOrNull() ?: 0
            }
            var body = ""
            if (len > 0) {
                val buf = CharArray(len); var r = 0
                while (r < len) { val n = br.read(buf, r, len - r); if (n < 0) break; r += n }
                body = String(buf, 0, r)
            }
            val u = Uri.parse("http://x" + first.split(" ").getOrElse(1) { "/" })
            var url = u.getQueryParameter("url")
            var title = u.getQueryParameter("title")
            if (body.isNotBlank()) try {
                val j = JSONObject(body); url = j.optString("url", url ?: ""); title = j.optString("title", title ?: "")
            } catch (_: Exception) {}
            val resp = when {
                u.path == "/ping" -> "NetPlay"
                u.path == "/cast" && !url.isNullOrBlank() -> {
                    ctx.startActivity(Intent(ctx, PlayerActivity::class.java).setData(Uri.parse(url))
                        .putExtra("title", title ?: "Cast").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "OK"
                }
                else -> "NOT_FOUND"
            }
            s.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: ${resp.length}\r\nConnection: close\r\n\r\n$resp").toByteArray())
        }
    }
}
