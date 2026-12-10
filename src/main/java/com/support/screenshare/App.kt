package com.support.screenshare

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.Gravity
import android.widget.*
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

fun post(url: String, body: ByteArray, type: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    return try {
        c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 8000; c.doOutput = true
        c.setRequestProperty("Content-Type", type)
        c.outputStream.use { it.write(body) }
        c.inputStream.bufferedReader().readText()
    } catch (e: Exception) { "" } finally { c.disconnect() }
}

class MainActivity : Activity() {
    private lateinit var st: TextView
    private var base = ""; private var code = ""; private var token = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val sp = getSharedPreferences("s", 0)
        val l = LinearLayout(this); l.orientation = LinearLayout.VERTICAL; l.setPadding(48, 96, 48, 48)
        val t = TextView(this); t.text = "📲 স্ক্রিন শেয়ার"; t.textSize = 22f
        val u = EditText(this); u.hint = "সাইট URL (https://yoursite.com)"; u.setText(sp.getString("u", ""))
        val c = EditText(this); c.hint = "৬ সংখ্যার কোড"; c.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        val k = CheckBox(this); k.text = "আমি সম্মতি দিচ্ছি: আমার স্ক্রিন এডমিন দেখবেন। যেকোনো সময় বন্ধ করতে পারব।"
        val btn = Button(this); btn.text = "কনফার্ম ও শেয়ার শুরু"
        st = TextView(this); st.gravity = Gravity.CENTER
        for (v in listOf(t, u, c, k, btn, st)) l.addView(v)
        setContentView(ScrollView(this).also { it.addView(l) })
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        btn.setOnClickListener {
            if (!k.isChecked) { st.text = "আগে সম্মতি দিন"; return@setOnClickListener }
            base = u.text.toString().trim().trimEnd('/'); code = c.text.toString().trim()
            sp.edit().putString("u", base).apply(); st.text = "যাচাই হচ্ছে..."
            Executors.newSingleThreadExecutor().execute {
                val r = post("$base/app.php?a=join", "{\"code\":\"$code\"}".toByteArray(), "application/json")
                val m = Regex("\"token\":\"(\\w+)\"").find(r)
                runOnUiThread {
                    if (m == null) st.text = "কোড ভুল / মেয়াদ শেষ / সাইট URL ঠিক নয়"
                    else {
                        token = m.groupValues[1]
                        val mp = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        startActivityForResult(mp.createScreenCaptureIntent(), 1)
                    }
                }
            }
        }
    }

    @Deprecated("ok")
    override fun onActivityResult(rq: Int, rc: Int, d: Intent?) {
        if (rq == 1 && rc == RESULT_OK && d != null) {
            val i = Intent(this, CaptureService::class.java).putExtra("rc", rc).putExtra("d", d)
                .putExtra("b", base).putExtra("c", code).putExtra("t", token)
            startForegroundService(i)
            st.text = "🔴 শেয়ার চলছে — বন্ধ করতে নোটিফিকেশনে 'বন্ধ করুন' চাপুন"
        } else st.text = "অনুমতি দেওয়া হয়নি"
    }
}

class CaptureService : Service() {
    private var proj: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var ir: ImageReader? = null
    private val h = Handler(Looper.getMainLooper())
    private val ex = Executors.newSingleThreadExecutor()
    private var last = 0L; private var base = ""; private var code = ""; private var tok = ""

    override fun onBind(i: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        if (i == null || i.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        base = i.getStringExtra("b")!!; code = i.getStringExtra("c")!!; tok = i.getStringExtra("t")!!
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("c", "Screen share", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, CaptureService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "c").setContentTitle("🔴 স্ক্রিন শেয়ার চলছে")
            .setContentText("এডমিন আপনার স্ক্রিন দেখছেন").setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(android.R.drawable.ic_delete, "বন্ধ করুন", stop).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
        val mp = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mp.getMediaProjection(i.getIntExtra("rc", 0), i.getParcelableExtra<Intent>("d")!!)
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, h)
        proj = p
        val dm = resources.displayMetrics
        val w = 540; val hh = dm.heightPixels * w / dm.widthPixels
        val r = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2); ir = r
        vd = p.createVirtualDisplay("s", w, hh, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h)
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage()
            if (img != null) {
                val now = System.currentTimeMillis()
                if (now - last < 700) img.close()
                else {
                    last = now
                    val pl = img.planes[0]; val pw = pl.rowStride / pl.pixelStride
                    val bmp = Bitmap.createBitmap(pw, hh, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(pl.buffer); img.close()
                    val o = ByteArrayOutputStream()
                    Bitmap.createBitmap(bmp, 0, 0, w, hh).compress(Bitmap.CompressFormat.JPEG, 45, o)
                    ex.execute {
                        val res = post("$base/app.php?a=frame&code=$code&token=$tok", o.toByteArray(), "image/jpeg")
                        if (res.contains("\"stop\":true")) h.post { stopSelf() }
                    }
                }
            }
        }, h)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { vd?.release(); ir?.close(); proj?.stop() } catch (e: Exception) {}
        ex.execute { post("$base/app.php?a=stop&code=$code&token=$tok", ByteArray(0), "text/plain") }
        ex.shutdown()
        super.onDestroy()
    }
}
