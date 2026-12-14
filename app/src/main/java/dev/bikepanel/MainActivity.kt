package dev.bikepanel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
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
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.TextView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var ride: RideTracker
    private lateinit var leanSensor: LeanSensor
    private lateinit var locationManager: LocationManager

    private lateinit var gauge: SpeedGaugeView
    private lateinit var leanView: LeanView
    private lateinit var map: MapView
    private lateinit var meMarker: Marker
    private lateinit var track: Polyline

    private var following = true
    private var lean = 0f
    private var maxLeanL = 0f
    private var maxLeanR = 0f

    private var demo: DemoRide? = null
    private var media: MediaController? = null

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().apply {
            load(applicationContext, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = packageName
        }
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        goImmersive()

        ride = RideTracker(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        leanSensor = LeanSensor(this, { displayRotation() }) { onLean(it) }

        gauge = findViewById(R.id.gauge)
        gauge.warnSpeed = prefs.getInt("warnSpeed", 100).toFloat()
        leanView = findViewById(R.id.lean)
        setupMap()
        setupButtons()

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        goImmersive()
        map.onResume()
        startLocation()
        leanSensor.start()
        connectMedia()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ui.post(tick)
        if (prefs.getBoolean("demo", false)) startDemo()
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        locationManager.removeUpdates(gpsListener)
        leanSensor.stop()
        runCatching { unregisterReceiver(batteryReceiver) }
        ui.removeCallbacks(tick)
        demo?.stop()
        ride.save()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        startLocation()
    }

    @Deprecated("Back does nothing: this screen is meant to stay up while riding.")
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

    // ---------------------------------------------------------------- GPS

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (demo == null) onLocation(location)
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, gpsListener, Looper.getMainLooper())
        }
        // Show roughly where we are straight away, before the first GPS fix.
        val last = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { locationManager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (last != null && meMarker.position.latitude == 0.0) {
            val p = GeoPoint(last.latitude, last.longitude)
            meMarker.position = p
            map.controller.setCenter(p)
        }
    }

    private fun onLocation(loc: Location) {
        ride.onLocation(loc)
        val p = GeoPoint(loc.latitude, loc.longitude)
        meMarker.position = p
        ride.bearing?.let { meMarker.rotation = -it }   // marker rotation is counter-clockwise
        if (ride.speedKmh >= 3f && ride.accuracyM <= 30f) {
            track.addPoint(p)
            if (track.actualPoints.size > 3000) track.setPoints(track.actualPoints.takeLast(2000))
        }
        if (following) {
            map.controller.animateTo(p)
            // Heading-up while moving so the road ahead is always "up" on the screen.
            val b = ride.bearing
            map.mapOrientation = if (b != null && ride.speedKmh > 5f) -b else map.mapOrientation
        }
        map.invalidate()
        gauge.setSpeed(ride.speedKmh)
        refreshTiles()
    }

    // ---------------------------------------------------------------- lean

    private fun onLean(deg: Float) {
        lean = deg
        // The side stand tilts the bike too, so only record max lean while riding.
        if (ride.speedKmh > 10f) {
            if (deg < 0 && -deg > maxLeanL) maxLeanL = -deg
            if (deg > 0 && deg > maxLeanR) maxLeanR = deg
        }
    }

    // ---------------------------------------------------------------- map

    private fun setupMap() {
        map = findViewById(R.id.map)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
        map.isTilesScaledToDpi = true
        map.controller.setZoom(17.0)
        map.overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
        map.overlayManager.tilesOverlay.loadingBackgroundColor = Color.parseColor("#15191F")
        map.overlayManager.tilesOverlay.loadingLineColor = Color.parseColor("#262C35")

        track = Polyline(map).apply {
            outlinePaint.color = Color.parseColor("#FFB020")
            outlinePaint.strokeWidth = 8f
            outlinePaint.strokeCap = Paint.Cap.ROUND
        }
        map.overlays.add(track)

        meMarker = Marker(map).apply {
            icon = BitmapDrawable(resources, arrowBitmap())
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            isFlat = true
            setInfoWindow(null)
            setOnMarkerClickListener { _, _ -> true }
        }
        map.overlays.add(meMarker)

        // Touching the map means "let me look around": stop following until recentre is tapped.
        map.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_MOVE) following = false
            false
        }
    }

    private fun arrowBitmap(): Bitmap {
        val s = (44 * resources.displayMetrics.density).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.parseColor("#55FFB020")
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        val path = Path().apply {
            moveTo(s / 2f, s * 0.12f)
            lineTo(s * 0.80f, s * 0.82f)
            lineTo(s / 2f, s * 0.66f)
            lineTo(s * 0.20f, s * 0.82f)
            close()
        }
        p.color = Color.parseColor("#FFB020")
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.04f; p.color = Color.WHITE
        c.drawPath(path, p)
        return bmp
    }

    // ---------------------------------------------------------------- buttons

    private fun setupButtons() {
        findViewById<View>(R.id.btnRecenter).setOnClickListener {
            following = true
            map.controller.animateTo(meMarker.position)
            if (ride.speedKmh <= 5f) map.mapOrientation = 0f
        }
        findViewById<View>(R.id.btnZoomIn).setOnClickListener { map.controller.zoomIn() }
        findViewById<View>(R.id.btnZoomOut).setOnClickListener { map.controller.zoomOut() }
        findViewById<View>(R.id.btnNavigate).setOnClickListener { openNavigation() }

        findViewById<View>(R.id.tileTrip).setOnLongClickListener {
            confirm("Reset trip, max speed and ride time?") { resetTrip() }; true
        }
        leanView.setOnLongClickListener {
            confirm("Recalibrate lean? Hold the bike upright first.") {
                leanSensor.calibrate(); maxLeanL = 0f; maxLeanR = 0f
            }; true
        }

        findViewById<View>(R.id.btnPrev).setOnClickListener { media?.transportControls?.skipToPrevious() }
        findViewById<View>(R.id.btnNext).setOnClickListener { media?.transportControls?.skipToNext() }
        findViewById<View>(R.id.btnPlay).setOnClickListener {
            val m = media
            if (m == null) {
                if (!hasMediaAccess()) askMediaAccess() else openMusicApp()
            } else if (m.playbackState?.state == PlaybackState.STATE_PLAYING) {
                m.transportControls.pause()
            } else {
                m.transportControls.play()
            }
        }
        findViewById<View>(R.id.musicInfo).setOnClickListener { openMusicApp() }
        findViewById<View>(R.id.btnApps).setOnClickListener { showMenu() }
    }

    private fun showMenu() {
        val demoLabel = if (demo != null) "Stop demo ride" else "Start demo ride (test indoors)"
        val items = arrayOf(
            "Open music app",
            "Open Google Maps",
            "Reset trip",
            "Recalibrate lean (bike upright)",
            "Speed warning: ${gauge.warnSpeed.roundToInt()} km/h",
            demoLabel,
            "Allow music controls",
            "Make this the home screen",
            "Phone settings"
        )
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openMusicApp()
                    1 -> openNavigation()
                    2 -> confirm("Reset trip, max speed and ride time?") { resetTrip() }
                    3 -> { leanSensor.calibrate(); maxLeanL = 0f; maxLeanR = 0f }
                    4 -> pickWarnSpeed()
                    5 -> if (demo != null) stopDemo() else startDemo()
                    6 -> askMediaAccess()
                    7 -> safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
                    8 -> safeStart(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .show()
    }

    private fun pickWarnSpeed() {
        val options = listOf(60, 80, 100, 120, 140)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Turn speed red above")
            .setItems(options.map { "$it km/h" }.toTypedArray()) { _, i ->
                gauge.warnSpeed = options[i].toFloat()
                prefs.edit().putInt("warnSpeed", options[i]).apply()
            }
            .show()
    }

    private fun resetTrip() {
        ride.resetTrip(); maxLeanL = 0f; maxLeanR = 0f
        track.setPoints(emptyList())
        refreshTiles()
    }

    private fun openNavigation() {
        val p = meMarker.position
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.latitude},${p.longitude}?q="))
        geo.setPackage("com.google.android.apps.maps")
        if (!safeStart(geo)) safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.latitude},${p.longitude}")))
    }

    private fun openMusicApp() {
        val pkg = media?.packageName
        val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        if (launch != null) { safeStart(launch); return }
        val pick = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        safeStart(pick)
    }

    private fun safeStart(i: Intent): Boolean = try {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }

    private fun confirm(msg: String, yes: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setMessage(msg)
            .setPositiveButton("Yes") { _, _ -> yes() }
            .setNegativeButton("No", null)
            .show()
    }

    // ---------------------------------------------------------------- music

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        attachController(list?.firstOrNull())
    }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshMusic()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshMusic()
        override fun onSessionDestroyed() { attachController(null) }
    }

    private fun hasMediaAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.contains(packageName)
    }

    private fun askMediaAccess() {
        confirm("To show and control songs from Spotify, YouTube Music etc., allow \"Bike Panel\" on the next screen.") {
            safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun connectMedia() {
        if (!hasMediaAccess()) { attachController(null); return }
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val cn = ComponentName(this, MediaListener::class.java)
        try {
            msm.removeOnActiveSessionsChangedListener(sessionsListener)
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn)
            attachController(msm.getActiveSessions(cn).firstOrNull())
        } catch (e: SecurityException) {
            attachController(null)
        }
    }

    private fun attachController(c: MediaController?) {
        media?.unregisterCallback(mediaCallback)
        media = c
        c?.registerCallback(mediaCallback, ui)
        refreshMusic()
    }

    private fun refreshMusic() {
        val title = findViewById<TextView>(R.id.songTitle)
        val artist = findViewById<TextView>(R.id.songArtist)
        val play = findViewById<TextView>(R.id.btnPlay)
        val m = media
        if (m == null) {
            title.text = if (hasMediaAccess()) "Nothing playing" else "Music"
            artist.text = if (hasMediaAccess()) "Start a song in any music app" else "Tap ▶ to allow music controls"
            play.text = "▶"
            return
        }
        val md = m.metadata
        title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Unknown"
        artist.text = listOfNotNull(
            md?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            appName(m.packageName)
        ).joinToString("  ·  ")
        play.text = if (m.playbackState?.state == PlaybackState.STATE_PLAYING) "❚❚" else "▶"
    }

    private fun appName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    // ---------------------------------------------------------------- status + tiles

    private var batteryText = ""
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val pct = if (level >= 0) level * 100 / scale else 0
            batteryText = "${if (plugged) "⚡" else "▮"} $pct%"
            findViewById<TextView>(R.id.battery).apply {
                text = batteryText
                setTextColor(if (!plugged && pct < 20) getColor(R.color.warn) else getColor(R.color.text))
            }
        }
    }

    private val clockFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    /** Twice a second: clock, GPS status, tiles, lean bar. */
    private val tick = object : Runnable {
        override fun run() {
            findViewById<TextView>(R.id.clock).text = clockFmt.format(Date())
            refreshGpsStatus()
            refreshTiles()
            leanView.set(if (ride.speedKmh > 3f || demo != null) lean else 0f, maxLeanL, maxLeanR)
            ui.postDelayed(this, 500)
        }
    }

    private fun refreshGpsStatus() {
        val v = findViewById<TextView>(R.id.gpsStatus)
        val age = System.currentTimeMillis() - ride.lastFixAt
        when {
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> {
                v.text = "GPS: no permission"; v.setTextColor(getColor(R.color.warn))
            }
            ride.lastFixAt == 0L || age > 5000 -> {
                v.text = "● GPS searching"; v.setTextColor(getColor(R.color.warn))
                if (age > 5000 && demo == null) gauge.setSpeed(0f)
            }
            ride.accuracyM > 20f -> {
                v.text = "● GPS ±${ride.accuracyM.roundToInt()} m"; v.setTextColor(getColor(R.color.accent))
            }
            else -> {
                v.text = "● GPS ±${ride.accuracyM.roundToInt()} m"; v.setTextColor(getColor(R.color.ok))
            }
        }
        findViewById<TextView>(R.id.heading).text = ride.bearing?.let { compass(it) } ?: ""
    }

    private fun refreshTiles() {
        findViewById<TextView>(R.id.trip).text = String.format(Locale.US, "%.1f", ride.tripKm)
        findViewById<TextView>(R.id.odo).text = String.format(Locale.US, "%.0f", ride.odoKm)
        findViewById<TextView>(R.id.max).text = ride.maxKmh.roundToInt().toString()
        findViewById<TextView>(R.id.avg).text = ride.avgKmh.roundToInt().toString()
        findViewById<TextView>(R.id.alt).text = ride.altitudeM?.roundToInt()?.toString() ?: "–"
        val mins = ride.movingMs / 60_000
        findViewById<TextView>(R.id.rideTime).text = String.format(Locale.US, "%d:%02d", mins / 60, mins % 60)
    }

    private fun compass(b: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return "${dirs[((b + 22.5f) / 45f).toInt() % 8]}  ${b.roundToInt()}°"
    }

    // ---------------------------------------------------------------- demo ride

    private fun startDemo() {
        demo?.stop()
        val start = meMarker.position.takeIf { it.latitude != 0.0 } ?: GeoPoint(18.5204, 73.8567)
        demo = DemoRide(start, ui, { onLocation(it) }, { onLean(it) }).also { it.start() }
        following = true
        findViewById<View>(R.id.demoBadge).visibility = View.VISIBLE
        prefs.edit().putBoolean("demo", true).apply()
    }

    private fun stopDemo() {
        demo?.stop(); demo = null
        findViewById<View>(R.id.demoBadge).visibility = View.GONE
        prefs.edit().putBoolean("demo", false).apply()
        map.mapOrientation = 0f
    }
}

/**
 * Fakes a ride so the whole dashboard can be checked indoors: speed rising and falling,
 * a winding route, and lean into each bend. Its distance does count on the trip meter.
 */
private class DemoRide(
    start: GeoPoint,
    private val ui: Handler,
    private val onLocation: (Location) -> Unit,
    private val onLean: (Float) -> Unit
) {
    private var lat = start.latitude
    private var lon = start.longitude
    private var t = 0.0
    private var heading = 30.0
    private var running = false

    private val step = object : Runnable {
        override fun run() {
            if (!running) return
            t += 0.5
            val kmh = 45 + 35 * sin(t / 9) + 8 * sin(t / 2.3)
            val turnRate = 14 * sin(t / 6)                 // degrees per second
            heading = (heading + turnRate * 0.5 + 360) % 360
            val ms = kmh / 3.6
            val d = ms * 0.5
            lat += d * cos(Math.toRadians(heading)) / 111_320.0
            lon += d * sin(Math.toRadians(heading)) / (111_320.0 * cos(Math.toRadians(lat)))

            val loc = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = lat; longitude = lon
                speed = ms.toFloat(); bearing = heading.toFloat()
                accuracy = 4f; altitude = 560 + 20 * sin(t / 30)
                time = System.currentTimeMillis()
            }
            onLocation(loc)
            // Lean for a coordinated turn: tan(lean) = v * yawRate / g
            val leanDeg = Math.toDegrees(kotlin.math.atan(ms * Math.toRadians(turnRate) / 9.81))
            onLean(leanDeg.toFloat())
            ui.postDelayed(this, 500)
        }
    }

    fun start() { running = true; ui.post(step) }
    fun stop() { running = false; ui.removeCallbacks(step) }
}
