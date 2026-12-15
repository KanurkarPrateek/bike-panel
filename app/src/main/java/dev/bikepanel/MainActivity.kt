package dev.bikepanel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * The whole screen is the shared display engine (assets/display) in a WebView, the same code the
 * studio previews with. This activity only gathers live data and passes it in twice a second.
 */
class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private lateinit var config: JSONObject
    private lateinit var needs: Set<String>
    private lateinit var ride: RideTracker
    private var leanSensor: LeanSensor? = null
    private lateinit var locationManager: LocationManager

    private var lat: Double? = null
    private var lon: Double? = null
    private var lean = 0f
    private var maxL = 0f
    private var maxR = 0f
    private var media: MediaController? = null
    private var artKey: Any? = null
    private var artUrl: String? = null
    private var pageReady = false

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.setBackgroundColor(Color.BLACK)

        config = JSONObject(assets.open("config.json").bufferedReader().use { it.readText() })
        needs = buildSet {
            val arr = config.optJSONArray("needs")
            for (i in 0 until (arr?.length() ?: 0)) add(arr!!.getString(i))
        }

        ride = RideTracker(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        if ("motion" in needs) leanSensor = LeanSensor(this, { displayRotation() }) { onLean(it) }

        web = WebView(this)
        setContentView(web)
        setupWeb()
        goImmersive()
        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        goImmersive()
        web.onResume()
        startLocation()
        leanSensor?.start()
        if ("media" in needs) connectMedia()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        web.onPause()
        locationManager.removeUpdates(gpsListener)
        leanSensor?.stop()
        ui.removeCallbacks(tick)
        ride.save()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        startLocation()
        askListenerAccess()
    }

    @Deprecated("Back does nothing: this screen stays up while riding.")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() {}

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.rotation ?: 1
        else windowManager.defaultDisplay.rotation

    private fun goImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    // ---------------------------------------------------------------- web display

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        web.setBackgroundColor(Color.BLACK)
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false   // assets load through android_asset, nothing else on the phone
        }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) { pageReady = true; push() }
            // Never navigate the display itself away; open links (e.g. inside the map) outside.
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url != null && url.startsWith("file:///android_asset/")) return false
                url?.let { safeStart(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
                return true
            }
        }
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/display/app.html")
    }

    /** Called from the page. Kept tiny: the config, and button presses. */
    inner class Bridge {
        @JavascriptInterface fun config(): String = config.toString()
        @JavascriptInterface fun action(name: String) { ui.post { onAction(name) } }
    }

    private fun onAction(name: String) {
        when (name) {
            "openMaps" -> openMaps()
            "openMusic" -> openMusicApp()
            "play" -> media?.let {
                if (it.playbackState?.state == PlaybackState.STATE_PLAYING) it.transportControls.pause()
                else it.transportControls.play()
            } ?: run { if (!hasListenerAccess()) askListenerAccess(force = true) else openMusicApp() }
            "next" -> media?.transportControls?.skipToNext()
            "prev" -> media?.transportControls?.skipToPrevious()
            "menu" -> showMenu()
            else -> if (name.startsWith("nav:")) navigateTo(name.removePrefix("nav:"))
        }
        push()
    }

    private val tick = object : Runnable {
        override fun run() { push(); ui.postDelayed(this, 500) }
    }

    /** Send the current ride state to the display. */
    private fun push() {
        if (!pageReady) return
        val d = JSONObject()
        val fresh = System.currentTimeMillis() - ride.lastFixAt < 5000
        d.put("speed", if (fresh) ride.speedKmh.toDouble() else 0.0)
        lat?.let { d.put("lat", it); d.put("lon", lon) }
        if (ride.lastFixAt > 0) d.put("accuracy", ride.accuracyM.toDouble())
        ride.bearing?.let { d.put("heading", it.toDouble()) }
        ride.altitudeM?.let { d.put("alt", it) }
        d.put("trip", ride.tripKm.toDouble()); d.put("odo", ride.odoKm.toDouble())
        d.put("rideMs", ride.movingMs); d.put("avg", ride.avgKmh.toDouble()); d.put("top", ride.maxKmh.toDouble())
        d.put("lean", if (ride.speedKmh > 3f) lean.toDouble() else 0.0)
        d.put("maxL", maxL.toDouble()); d.put("maxR", maxR.toDouble())
        batteryPct()?.let { d.put("battery", it) }

        Nav.state?.takeIf { System.currentTimeMillis() - it.at < 5 * 60_000 }?.let { n ->
            d.put("nav", JSONObject().put("active", true).put("dist", n.dist).put("instruction", n.instruction)
                .put("icon", n.icon ?: JSONObject.NULL).put("eta", n.eta).put("left", n.left).put("total", n.total))
        }
        media?.let { m ->
            val md = m.metadata
            d.put("music", JSONObject()
                .put("title", md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
                .put("artist", md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "")
                .put("app", appName(m.packageName))
                .put("playing", m.playbackState?.state == PlaybackState.STATE_PLAYING)
                .put("art", albumArt(md) ?: JSONObject.NULL))
        }
        web.evaluateJavascript("window.BP&&BP.update($d)", null)
    }

    // ---------------------------------------------------------------- permissions

    private fun askPermissions() {
        if ("gps" in needs && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
        } else askListenerAccess()
    }

    private fun hasListenerAccess(): Boolean =
        (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)

    /** Google Maps turns and music both need notification access; ask once, explain why. */
    private fun askListenerAccess(force: Boolean = false) {
        if (!("nav" in needs || "media" in needs) || hasListenerAccess()) return
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        if (!force && prefs.getBoolean("askedListener", false)) return
        prefs.edit().putBoolean("askedListener", true).apply()
        val what = listOfNotNull(
            if ("nav" in needs) "show Google Maps' next turn" else null,
            if ("media" in needs) "show and control your music" else null
        ).joinToString(" and ")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("One more permission")
            .setMessage("To $what, allow \"${getString(R.string.app_name)}\" on the next screen. It only reads Google Maps and music apps.")
            .setPositiveButton("Continue") { _, _ -> safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .setNegativeButton("Later", null)
            .show()
    }

    // ---------------------------------------------------------------- GPS

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            ride.onLocation(location)
            lat = location.latitude; lon = location.longitude
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if ("gps" !in needs) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, gpsListener, Looper.getMainLooper())
        }
        if (lat == null) {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { runCatching { locationManager.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
                ?.let { lat = it.latitude; lon = it.longitude }
        }
    }

    private fun onLean(deg: Float) {
        lean = deg
        if (ride.speedKmh > 10f) {   // the side stand tilts the bike too
            if (deg < 0 && -deg > maxL) maxL = -deg
            if (deg > 0 && deg > maxR) maxR = deg
        }
    }

    // ---------------------------------------------------------------- music

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        attach(list?.firstOrNull())
    }
    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = push()
        override fun onPlaybackStateChanged(state: PlaybackState?) = push()
        override fun onSessionDestroyed() = attach(null)
    }

    private fun connectMedia() {
        if (!hasListenerAccess()) return
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val cn = ComponentName(this, MediaListener::class.java)
        try {
            msm.removeOnActiveSessionsChangedListener(sessionsListener)
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn)
            attach(msm.getActiveSessions(cn).firstOrNull())
        } catch (e: SecurityException) { attach(null) }
    }

    private fun attach(c: MediaController?) {
        media?.unregisterCallback(mediaCallback)
        media = c
        c?.registerCallback(mediaCallback, ui)
        push()
    }

    /** Album art as a small data URL, re-encoded only when the song changes. */
    private fun albumArt(md: MediaMetadata?): String? {
        val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: return null
        val key = md?.getString(MediaMetadata.METADATA_KEY_TITLE) to bmp.generationId
        if (key != artKey) {
            artKey = key
            artUrl = MediaListener.dataUrl(Bitmap.createScaledBitmap(bmp, 128, 128, true))
        }
        return artUrl
    }

    private fun appName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("")

    // ---------------------------------------------------------------- actions

    private fun openMaps() {
        // If Google Maps is navigating, this brings it back; otherwise it opens ready to search.
        val launch = packageManager.getLaunchIntentForPackage(MediaListener.MAPS)
        if (launch != null && safeStart(launch)) return
        safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${lat ?: 0.0},${lon ?: 0.0}")))
    }

    /** Start Google Maps turn-by-turn to a place or a search ("petrol pump"), in two-wheeler mode. */
    private fun navigateTo(raw: String) {
        val q = raw.filter { it >= ' ' }.trim().take(120)
        if (q.isEmpty()) return
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q) + "&mode=l"))
            .setPackage(MediaListener.MAPS)
        if (safeStart(nav)) return
        safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&travelmode=two-wheeler&destination=" + Uri.encode(q))))
    }

    private fun openMusicApp() {
        val launch = media?.packageName?.let { packageManager.getLaunchIntentForPackage(it) }
        if (launch != null) { safeStart(launch); return }
        safeStart(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
    }

    private fun showMenu() {
        val items = arrayOf("Reset trip", "Recalibrate lean (bike upright)", "Allow Google Maps turns & music", "Make this the home screen", "Phone settings")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setItems(items) { _, i ->
                when (i) {
                    0 -> { ride.resetTrip(); maxL = 0f; maxR = 0f }
                    1 -> { leanSensor?.calibrate(); maxL = 0f; maxR = 0f }
                    2 -> safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    3 -> safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
                    4 -> safeStart(Intent(Settings.ACTION_SETTINGS))
                }
            }.show()
    }

    private fun safeStart(i: Intent): Boolean = try {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }

    private fun batteryPct(): Int? {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        return if (level >= 0) level * 100 / scale else null
    }
}
