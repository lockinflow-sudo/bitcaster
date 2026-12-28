package dev.projectx.arcade

import android.content.Intent
import android.hardware.input.InputManager
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.roundToInt

/** GitHub sends this to the newest published release. */
private const val LATEST = "https://github.com/lockinflow-sudo/bitcaster/releases/latest"

private enum class Page(val title: String) {
    MENU("Settings"), HELP("Help and about"),
    MOTION("Motion"), TILT("Tilt"), ACTIVE("Active Play"), VIBRATION("Vibration"), SKIN("Colour"), LICENSES("Licenses"), LICENSE("License"),
    CONTROLLERS("Controllers"), CONTROLLER("Controller"), SETUP("Button layout"), CAR("Android Auto"), FORGET("Forget")
}

/**
 * Settings opens on a short menu of switches and tiles. Each tile opens a page in the same sheet, and Back returns
 * to the page above. Sensors only run while their own page is open.
 */
internal fun ComponentActivity.settings(tilt: TiltSensor, feedback: Feedback = Feedback(this),
    active: ActiveSensor = ActiveSensor(this), help: (() -> Unit)? = null,
    storage: (() -> Unit)? = null, pair: (() -> Unit)? = null, restyle: () -> Unit = {}, done: () -> Unit = {}): Sheet {
    val sheet = Sheet(this, Page.MENU.title)
    var page = Page.MENU
    var license = License.BITCASTER
    val saved = SavedControllers(this)
    var chosen: SavedControllers.Entry? = null
    val input = getSystemService(InputManager::class.java)
    fun connected() = input.gamepads().map { it.descriptor }.toSet()
    var live = connected()
    fun stack() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val tiltPage = stack()
    val activeGroup = stack()
    val vibrationPage = stack()

    val preview = label("", 17f, mint, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(54)
        background = round(panel, 14)
    }
    val calibrate = label("Set neutral position", 16f, mint, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        tap { tilt.calibrate(); toast("Neutral position saved for this orientation.") }
    }
    val threshold = label("", 14f, muted)
    fun showThreshold() {
        threshold.text = "Press at ${tilt.options.pressAngle}°  ·  Release at ${tilt.options.deadZone}°"
    }
    fun refresh() {
        val options = tilt.options
        showThreshold()
        calibrate.isEnabled = false
        calibrate.alpha = .45f
        preview.text = when {
            !tilt.available -> "Motion sensor unavailable"
            !options.enabled -> "Tilt is off"
            else -> "Hold your phone steady…"
        }
        if (!options.enabled) {
            tilt.stop()
            return
        }
        val started = tilt.start { delta, pad ->
            if (!calibrate.isEnabled) {
                calibrate.isEnabled = true
                calibrate.alpha = 1f
            }
            val direction = when (pad.y) {
                -1 -> listOf("↖", "↑", "↗")
                1 -> listOf("↙", "↓", "↘")
                else -> listOf("←", "Center", "→")
            }[pad.x + 1]
            val reading = "$direction   ·   X ${delta.right.roundToInt()}°   Y ${delta.down.roundToInt()}°"
            if (preview.text != reading) preview.text = reading
        }
        if (!started) preview.text = "Motion sensor unavailable"
    }

    fun heading(into: LinearLayout, title: String) =
        into.addView(label(title, 17f, mint, true).apply { setPadding(0, dp(14), 0, dp(2)) })

    fun toggle(into: LinearLayout, title: String, checked: Boolean, available: Boolean = true,
        change: (Boolean) -> Unit): Switch = Switch(this).apply {
        text = title
        textSize = 16f
        minHeight = dp(48)
        isChecked = checked
        isEnabled = available
        setOnCheckedChangeListener { _, on -> change(on) }
        into.addView(this, -1, -2)
    }

    val refreshSliders = mutableListOf<() -> Unit>()
    fun slider(into: LinearLayout, title: String, value: Int, maximum: Int, unit: String,
        minimum: Int = 1, step: Int = 1, current: (() -> Int)? = null, change: (Int) -> Unit) {
        val caption = label("$title   $value$unit", 15f)
        into.addView(caption)
        into.addView(SeekBar(this).apply {
            contentDescription = title
            max = (maximum - minimum) / step
            progress = (value - minimum) / step
            minimumHeight = dp(44)
            if (current != null) refreshSliders += {
                progress = (current() - minimum) / step
                caption.text = "$title   ${current()}$unit"
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val selected = minimum + progress * step
                    caption.text = "$title   $selected$unit"
                    change(selected)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }, -1, -2)
    }

    /** A menu line: its name, what it is set to now, and an arrow. */
    fun entry(title: String, summary: String, enabled: Boolean = true, open: () -> Unit): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(16), dp(8), dp(12), dp(8))
            background = round(panel, 14)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 16f, android.graphics.Color.WHITE, true))
                addView(label(summary, 14f, muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("›", 24f, muted, true))
            contentDescription = "$title. $summary"
            isEnabled = enabled
            if (enabled) tap(open) else alpha = .45f
        }
    fun ViewGroup.addEntry(view: View) =
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

    /** "BitCaster 0.2.9 (12)", marked as a Dev build when installed beside the released app. */
    fun versionLine(): String {
        val info = packageManager.getPackageInfo(packageName, 0)
        val dev = if (packageName.endsWith(".dev")) "  ·  Dev build" else ""
        return "BitCaster ${info.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})$dev"
    }

    // Active Play
    val movement = label("Ready", 17f, mint, true).apply {
        background = round(panel, 14)
        gravity = Gravity.CENTER
        minHeight = dp(50)
    }
    val teach = label("", 15f, mint, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
    }
    val reset = label("Reset jump calibration", 14f, muted).apply {
        gravity = Gravity.CENTER
        minHeight = dp(44)
    }
    val samples = mutableListOf<Float>()
    var learning = false
    var allowedAt = 0L
    fun calibrationControls() {
        val usable = active.options.jump != JumpKey.OFF && active.options.hold == JumpHold.MOTION
        teach.visibility = if (usable) View.VISIBLE else View.GONE
        reset.visibility = if (usable && !learning && active.profile != null) View.VISIBLE else View.GONE
        teach.text = when {
            learning -> "Cancel calibration"
            active.profile == null -> "Calibrate jump height"
            else -> "Recalibrate jump height"
        }
    }
    fun prompt() {
        movement.text = when (samples.size) {
            0 -> "Do one low hop · 1 of 2"
            1 -> "Pause, then repeat the low hop · 2 of 2"
            2 -> "Pause, then jump higher · 1 of 2"
            else -> "Pause, then repeat the higher jump · 2 of 2"
        }
    }
    fun previewMovement() {
        learning = false
        calibrationControls()
        val options = active.options
        if (!options.enabled || !active.available) {
            active.stop()
            movement.text = if (active.available) "Active Play is off" else "Accelerometer unavailable"
            return
        }
        val ready = when {
            options.jump == JumpKey.OFF && !options.detectRun -> "Choose a jump or run control"
            options.jump == JumpKey.OFF -> "Ready · Try three steps"
            !options.detectRun -> "Ready · Try a jump"
            else -> "Ready · Try a jump or three steps"
        }
        var jumps = 0
        var wasJumping = false
        var pressedAt = 0L
        var heldFor = 0L
        movement.text = ready
        if (!active.start { state ->
            if (learning) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (state.jumping && !wasJumping && now >= allowedAt) {
                    samples.add(active.jumpScore)
                    allowedAt = now + 1000
                    if (samples.size < 4) prompt()
                    else {
                        val learned = JumpProfile.learn(samples[0], samples[1], samples[2], samples[3])
                        if (learned != null) active.setCalibration(learned)
                        learning = false
                        calibrationControls()
                        toast(if (learned == null) "Jumps too similar. Try again. Calibration unchanged."
                            else "Jump calibration saved")
                    }
                }
                wasJumping = state.jumping
                if (!learning) {
                    jumps = 0
                    movement.text = ready
                }
                return@start
            }
            if (state.jumping && !wasJumping) {
                jumps++
                pressedAt = android.os.SystemClock.elapsedRealtime()
            }
            if (!state.jumping && wasJumping) heldFor = android.os.SystemClock.elapsedRealtime() - pressedAt
            wasJumping = state.jumping
            val height = when {
                heldFor >= 500 -> "High"
                heldFor >= 200 -> "Medium"
                else -> "Low"
            }
            val pace = if (state.running) "Run" else "Walk"
            movement.text = when {
                state.jumping && state.running -> "Jump + Run"
                state.jumping -> "Jump · ${options.jump.label}"
                state.moving && jumps > 0 -> "$pace · ${state.cadence} steps/min\nLast jump · $height · ${heldFor} ms"
                state.running -> "Run · ${state.cadence} steps/min · ${options.run.label}"
                state.moving -> "Walk · ${state.cadence} steps/min"
                jumps > 0 -> "Jumps $jumps · $height · ${heldFor} ms"
                else -> ready
            }
        }) movement.text = "Accelerometer unavailable"
    }

    /** Starts the live preview for the page on screen, and stops the sensors any other page used. */
    fun resume() {
        if (page != Page.TILT) tilt.stop()
        if (page != Page.ACTIVE) active.stop()
        when (page) {
            Page.TILT -> refresh()
            Page.ACTIVE -> previewMovement()
            else -> Unit
        }
    }
    fun configureActive(value: ActiveOptions) {
        active.configure(value)
        resume()
    }
    fun motion(into: LinearLayout, title: String, checked: Boolean, change: (Boolean) -> TiltOptions) =
        toggle(into, title, checked, tilt.available) { tilt.configure(change(it)); resume() }

    activeGroup.addView(movement, -1, -2)
    activeGroup.addView(label("Hold your phone securely near your chest. Jump or give it a quick upward lift. Take two gentle steps to walk. Jog faster to run. Tap a mapping to change it.", 14f, muted).apply {
        setPadding(0, dp(8), 0, dp(6))
    })
    val mappings = mutableListOf<() -> Unit>()
    fun mapping(title: String, current: () -> String, next: (ActiveOptions) -> ActiveOptions) {
        val row = label("", 16f, mint, true).apply {
            minHeight = dp(48)
            tap {
                configureActive(next(active.options))
                mappings.forEach { it() }
            }
        }
        mappings += { row.text = "$title   ·   ${current()}   ›" }
        activeGroup.addView(row, -1, -2)
    }
    activeGroup.addView(label("Use platformer controls  ·  A jump + B run", 15f, mint, true).apply {
        gravity = Gravity.CENTER
        background = round(panel, 14)
        minHeight = dp(48)
        tap {
            configureActive(active.options.platformer())
            mappings.forEach { it() }
            toast("Jump A · Run B · Automatic · Right")
        }
    }, -1, -2)

    heading(activeGroup, "Jump")
    mapping("Jump", { active.options.jump.label }) {
        it.copy(jump = JumpKey.entries[(it.jump.ordinal + 1) % JumpKey.entries.size]).distinctButtons()
    }
    mapping("Jump hold", { active.options.hold.label }) {
        it.copy(hold = JumpHold.entries[(it.hold.ordinal + 1) % JumpHold.entries.size])
    }
    activeGroup.addView(label("Motion uses takeoff strength and airtime. Calibrate to match your low and high jumps. Choose High for a full press on every jump or Short for a quick tap.", 14f, muted).apply {
        setPadding(0, 0, 0, dp(10))
    })
    slider(activeGroup, "Jump sensitivity", active.options.jumpSensitivity, 10, " / 10") {
        configureActive(active.options.copy(jumpSensitivity = it))
    }
    teach.tap {
        if (learning) {
            active.stop()
            previewMovement()
        } else {
            samples.clear()
            learning = true
            allowedAt = android.os.SystemClock.elapsedRealtime() + 300
            calibrationControls()
            prompt()
        }
    }
    reset.tap {
        active.setCalibration(null)
        calibrationControls()
        toast("Jump calibration reset")
    }
    activeGroup.addView(teach, -1, -2)
    activeGroup.addView(reset, -1, -2)

    heading(activeGroup, "Run")
    mapping("Run mode", { active.options.runMode.label }) {
        it.copy(runMode = RunMode.entries[(it.runMode.ordinal + 1) % RunMode.entries.size])
    }
    mapping("Run button", { active.options.run.label }) {
        val next = RunKey.entries[(it.run.ordinal + 1) % RunKey.entries.size]
        val jump = if (next.name != it.jump.name) it.jump else if (next == RunKey.A) JumpKey.B else JumpKey.A
        it.copy(run = next, jump = jump)
    }
    mapping("Step direction", { active.options.direction.label }) {
        it.copy(direction = RunDirection.entries[(it.direction.ordinal + 1) % RunDirection.entries.size])
    }
    activeGroup.addView(label("Automatic adds the run button at your target pace. Always run adds it while moving. Manual leaves it to you. Tilt or touch to steer. Step direction applies when the phone is level.", 14f, muted).apply {
        setPadding(0, 0, 0, dp(10))
    })
    slider(activeGroup, "Run threshold", active.options.threshold, 210, " steps/min", 90, 5, { active.options.threshold }) {
        configureActive(active.options.copy(threshold = it))
    }
    slider(activeGroup, "Momentum", active.options.momentum, 1000, " ms", 250, 50, { active.options.momentum }) {
        configureActive(active.options.copy(momentum = it))
    }
    activeGroup.addView(label("Momentum keeps movement going between steps. A jump carries your pace through landing.", 14f, muted))
    slider(activeGroup, "Step sensitivity", active.options.stepSensitivity, 10, " / 10",
        current = { active.options.stepSensitivity }) {
        configureActive(active.options.copy(stepSensitivity = it))
    }
    mappings.forEach { it() }

    // Vibration
    var rumble: Switch? = null
    if (feedback.available) {
        val test = label("Test vibration", 16f, mint, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = round(panel, 14)
            tap { feedback.pulse() }
        }
        fun updateTest() {
            test.isEnabled = feedback.options.rumble
            test.alpha = if (test.isEnabled) 1f else .45f
        }
        updateTest()
        rumble = toggle(vibrationPage, "Rumble", feedback.options.rumble) {
            feedback.configure(feedback.options.copy(rumble = it))
            updateTest()
        }
        slider(vibrationPage, "Rumble intensity", feedback.options.intensity, 100, "%") {
            feedback.configure(feedback.options.copy(intensity = it))
        }
        vibrationPage.addView(test, -1, -2)
        toggle(vibrationPage, "Native game rumble", feedback.options.native) {
            feedback.configure(feedback.options.copy(native = it))
        }
        toggle(vibrationPage, "Experimental impact detection", feedback.options.impacts) {
            feedback.configure(feedback.options.copy(impacts = it))
        }
        vibrationPage.addView(label("Rumble follows supported games. Impact detection also reacts to brief screen flashes and may miss hits or trigger on other effects.", 14f, muted))
        toggle(vibrationPage, "Button feedback", feedback.options.buttons) {
            feedback.configure(feedback.options.copy(buttons = it))
        }
    }

    // Tilt
    tiltPage.addView(preview, -1, -2)
    if (tilt.available) {
        tiltPage.addView(label("Hold the phone in your playing position and set neutral. Lower an edge to move that way. Touch the D-pad to take over.", 14f, muted).apply {
            setPadding(0, dp(10), 0, 0)
        })
        tiltPage.addView(calibrate, -1, -2)
        if (tilt.enhancedAvailable) motion(tiltPage, "Enhanced gyroscope tracking", tilt.options.enhanced) {
            tilt.options.copy(enhanced = it)
        }
        slider(tiltPage, "Sensitivity", tilt.options.sensitivity, 10, " / 10") {
            tilt.configure(tilt.options.copy(sensitivity = it))
            showThreshold()
        }
        slider(tiltPage, "Dead zone", tilt.options.deadZone, 15, "°") {
            tilt.configure(tilt.options.copy(deadZone = it))
            showThreshold()
        }
        tiltPage.addView(threshold)
        motion(tiltPage, "Left and right only", tilt.options.horizontalOnly) { tilt.options.copy(horizontalOnly = it) }
        motion(tiltPage, "Invert up and down", tilt.options.invertY) { tilt.options.copy(invertY = it) }
    }

    var wizard: Sheet? = null
    lateinit var open: (Page) -> Unit

    // What people change often is a switch here. Everything else is one tap away.
    fun showMenu() {
        sheet.tiles(buildList {
            if (AutoRotate.available(this@settings)) add(Tile("Auto-rotate", on = AutoRotate.enabled(this@settings),
                change = { AutoRotate.enable(this@settings, it) }))
            if (feedback.available) add(Tile("Rumble", on = feedback.options.rumble,
                change = { feedback.configure(feedback.options.copy(rumble = it)) }))
            if (tilt.available) add(Tile("Tilt", on = tilt.options.enabled,
                change = { tilt.configure(tilt.options.copy(enabled = it)) }))
            if (active.available) add(Tile("Active Play", on = active.options.enabled,
                change = { active.configure(active.options.copy(enabled = it)) }))
        })
        fun link(to: Page, detail: String, name: String = to.title) = Tile(name, detail, close = false) { open(to) }
        sheet.tiles(buildList {
            if (tilt.available || active.available) add(link(Page.MOTION, "Tilt, Active Play"))
            if (feedback.available) add(link(Page.VIBRATION, "Strength ${feedback.options.intensity}%"))
            add(link(Page.SKIN, Skins.summary))
            add(link(Page.CONTROLLERS, if (live.isNotEmpty()) "${live.size} connected"
                else saved.all().size.let { if (it == 0) "None saved" else "$it saved" }))
            if (BuildConfig.CAR_AUDIO && android.os.Build.VERSION.SDK_INT >= 35)
                add(link(Page.CAR, if (carSound == CarSound.PHONE) "Phone sound" else "Car speakers"))
            if (storage != null) add(Tile("Storage", Storage.limit(this@settings).let {
                if (it == 0L) "No limit" else "Limit ${Storage.limitSize(this@settings, it)}"
            }) { storage() })
            add(link(Page.HELP, if (help != null) "Share, updates" else "Updates, licenses", "Help"))
        })
        sheet.option("Done", mint, centered = true) {}
    }

    fun showLicenses() {
        sheet.control(label("BitCaster is free software. Its source, and links to the source of its emulator cores, are at " +
            "github.com/lockinflow-sudo/bitcaster.\n\nDon’t sell BitCaster with the Snes9x core inside.", 14f, muted).apply {
            setPadding(dp(10), dp(4), dp(10), dp(8))
        })
        for (each in License.entries) {
            if (each == License.PPSSPP && !BuildConfig.PSP || each == License.PLAY && !BuildConfig.PS2) continue
            sheet.addEntry(entry(each.title, each.about) { license = each; open(Page.LICENSE) })
        }
    }

    fun showHelp() {
        if (help != null) sheet.addEntry(entry("Help", "Games, controllers and casting") {
            sheet.dismiss()
            help()
        })
        if (help != null) sheet.addEntry(entry("Share BitCaster", ShareApp.DETAIL) { ShareApp.open(this) })
        sheet.addEntry(entry(Page.LICENSES.title, "BitCaster and what it’s built from") { open(Page.LICENSES) })
        // The browser opens the page, so BitCaster itself needs no internet access.
        sheet.addEntry(entry("See the latest version", versionLine()) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LATEST))) }
                .onFailure { toast("No browser found. Go to github.com/lockinflow-sudo/bitcaster.") }
        })
    }

    fun showCar() {
        sheet.control(label("Where games play their sound in the car. A sound chosen in a game’s pause menu is kept for that game. Wireless Android Auto delays car speakers.", 14f, muted).apply {
            setPadding(dp(10), dp(4), dp(10), dp(8))
        })
        for (sound in CarSound.entries) sheet.item(sound.label, null, mark = if (sound == carSound) "✓" else null) {
            carSound = sound
            open(Page.CAR)
        }
        val group = stack().apply {
            setPadding(dp(16), dp(4), dp(12), dp(10))
            background = round(panel, 14)
        }
        toggle(group, "Low latency audio", fastCarAudio) { fastCarAudio = it }
        group.addView(label("Turn off if sound crackles. Applies to the next game you start.", 14f, muted))
        sheet.addEntry(group)
    }

    fun bluetoothSettings() {
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
            .onFailure { toast("Bluetooth settings unavailable.") }
    }

    fun showControllers() = sheet.controllers(this, controllerList(saved.all(), input.gamepads(), pairedKinds()), pair) {
        chosen = it
        open(Page.CONTROLLER)
    }

    fun showController() {
        val entry = chosen ?: return
        sheet.controller(this, entry, entry.descriptor in live, saved.all().any { it.descriptor == entry.descriptor },
            ::bluetoothSettings, { open(Page.SETUP) }) { open(Page.FORGET) }
    }

    fun showForget() {
        val entry = chosen ?: return
        sheet.forgetController(this, entry) { unpair ->
            saved.forget(entry.descriptor)
            PadSetups.forget(this, entry.descriptor)
            toast("Forgot ${entry.name}")
            open(Page.CONTROLLERS)
            if (unpair) bluetoothSettings()
        }
    }

    fun showLicense() {
        val file = if (license == License.PPSSPP) "ppsspp.txt" else license.file
        val text = assets.open("licenses/$file").bufferedReader().use { it.readText() }
        // The originals are indented for a wide page.
        sheet.control(label(text.lines().joinToString("\n") { it.trim() }.trim(), 12f, muted).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
        })
    }

    fun showMotion() {
        val column = stack()
        lateinit var tiltOptions: View
        lateinit var activeOptions: View
        lateinit var calibration: View
        fun update() {
            tiltOptions.alpha = if (tilt.options.enabled) 1f else .45f
            tiltOptions.isEnabled = tilt.options.enabled
            activeOptions.alpha = if (active.options.enabled) 1f else .45f
            activeOptions.isEnabled = active.options.enabled
            calibration.visibility = if (active.options.enabled) View.VISIBLE else View.GONE
        }
        toggle(column, "Tilt controls", tilt.options.enabled, tilt.available) {
            tilt.configure(tilt.options.copy(enabled = it))
            update()
        }
        if (!tilt.available) column.addView(label("Tilt needs a motion sensor.", 14f, muted))
        tiltOptions = entry("Tilt options", "Sensitivity ${tilt.options.sensitivity}  ·  Dead zone ${tilt.options.deadZone}°",
            tilt.available) { if (tilt.options.enabled) open(Page.TILT) }
        column.addEntry(tiltOptions)

        column.addView(View(this), -1, dp(16))
        toggle(column, "Active Play", active.options.enabled, active.available) {
            active.configure(active.options.copy(enabled = it))
            update()
        }
        if (!active.available) column.addView(label("Active Play needs an accelerometer.", 14f, muted))
        activeOptions = entry("Active Play options",
            "Jump ${active.options.jump.label}  ·  Run ${active.options.run.label}  ·  ${active.options.runMode.label}",
            active.available) { if (active.options.enabled) open(Page.ACTIVE) }
        column.addEntry(activeOptions)

        val profile = active.pace
        calibration = stack().apply {
            setPadding(0, dp(14), 0, 0)
            if (tilt.available && active.available) {
                addView(label("Calibration wizard", 16f, panel, true).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    background = round(mint, 14)
                    tap {
                        if (wizard != null) return@tap
                        active.stop()
                        tilt.stop()
                        wizard = CalibrationWizard(this@settings, tilt, active) {
                            wizard = null
                            if (sheet.isShowing &&
                                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                                refreshSliders.forEach { it() }
                                open(page)
                            }
                        }.sheet.also { it.show() }
                    }
                }, -1, -2)
                addView(label(if (profile == null) "Set neutral, jump height and three movement speeds"
                    else "Walk ${profile.walk}   ·   Jog ${profile.jog}   ·   Run ${profile.run} steps/min",
                    14f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, dp(4))
                }, -1, -2)
            }
        }
        column.addView(calibration, -1, -2)
        update()
        sheet.control(column)
    }

    fun showSkin() {
        val column = stack()
        val skin = Skins.skin
        val swatches = GridLayout(this).apply { columnCount = 4 }
        val hue = label("", 15f)
        val light = label("", 15f)
        lateinit var mark: () -> Unit
        fun pick(color: Int) {
            Skins.choose(this, skin, color)
            restyle()
            mark()
        }
        val rings = skin.presets.map { swatch ->
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = swatch.name
                setPadding(0, dp(6), 0, dp(6))
                addView(View(context).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(swatch.color)
                    }
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(label(swatch.name, 12f, muted).apply { gravity = Gravity.CENTER })
                tap { pick(swatch.color) }
            }.also {
                swatches.addView(it, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0 })
            }
        }
        column.addView(swatches, -1, -2)

        heading(column, "Your own colour")
        fun seek(caption: TextView, max: Int, value: () -> Int, change: (Int) -> Unit) = SeekBar(this).apply {
            this.max = max
            progress = value()
            minimumHeight = dp(44)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) change(progress)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
            column.addView(caption)
            column.addView(this, -1, -2)
        }
        val (h0, s0, l0) = hsl(Skins.color)
        var h = h0.roundToInt()
        var l = (l0 * 100).roundToInt()
        val s = s0.coerceAtLeast(skin.custom)
        val dark = (skin.lightness.start * 100).roundToInt()
        val bright = (skin.lightness.endInclusive * 100).roundToInt()
        val hueBar = seek(hue, 359, { h }) { h = it; pick(color(h.toFloat(), s, l / 100f)) }.apply {
            contentDescription = "Colour"
        }
        val lightBar = seek(light, bright - dark, { l - dark }) { l = it + dark; pick(color(h.toFloat(), s, l / 100f)) }.apply {
            contentDescription = "Brightness"
        }
        mark = {
            val (hh, _, ll) = hsl(Skins.color)
            hue.text = "Colour   ${skin.swatch(Skins.color)?.name ?: "Your colour"}"
            light.text = "Brightness   ${(ll * 100).roundToInt()}%"
            if (!hueBar.isPressed) hueBar.progress = hh.roundToInt()
            if (!lightBar.isPressed) lightBar.progress = (ll * 100).roundToInt() - dark
            rings.forEachIndexed { i, ring ->
                ring.background = if (skin.presets[i].color == Skins.color) round(panel, 14, mint) else null
            }
        }
        mark()
        column.addView(label("Reset to ${skin.presets[0].name}", 15f, mint, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            tap { pick(skin.presets[0].color) }
        }, -1, -2)
        column.addView(label("Everything else takes the new colour when you close Settings.", 14f, muted))
        sheet.control(column)
    }

    open = { next ->
        page = next
        sheet.page(if (next == Page.LICENSE) license.title else next.title)
        sheet.back = when (next) {
            Page.MENU -> null
            Page.TILT, Page.ACTIVE -> { -> open(Page.MOTION) }
            Page.LICENSES -> { -> open(Page.HELP) }
            Page.LICENSE -> { -> open(Page.LICENSES) }
            Page.CONTROLLER -> { -> open(Page.CONTROLLERS) }
            Page.FORGET, Page.SETUP -> { -> open(Page.CONTROLLER) }
            else -> { -> open(Page.MENU) }
        }
        // License texts are long, so Back goes above them.
        if (next == Page.LICENSE) sheet.option("Back", close = false) { sheet.back?.invoke() }
        when (next) {
            Page.MENU -> showMenu()
            Page.HELP -> showHelp()
            Page.MOTION -> showMotion()
            Page.TILT -> sheet.control(tiltPage)
            Page.ACTIVE -> sheet.control(activeGroup)
            Page.VIBRATION -> {
                // The first page has this switch too.
                rumble?.isChecked = feedback.options.rumble
                sheet.control(vibrationPage)
            }
            Page.SKIN -> showSkin()
            Page.LICENSES -> showLicenses()
            Page.LICENSE -> showLicense()
            Page.CONTROLLERS -> showControllers()
            Page.CONTROLLER -> showController()
            Page.CAR -> showCar()
            Page.FORGET -> showForget()
            Page.SETUP -> chosen?.let { entry ->
                sheet.setUpController(this, entry, "Back", { open(Page.CONTROLLER) }) { open(Page.CONTROLLER) }
            }
        }
        if (next != Page.MENU && next != Page.LICENSE && next != Page.SETUP) sheet.option("Back", close = false) { sheet.back?.invoke() }
        if (next != Page.VIBRATION) feedback.stop()
        resume()
    }
    open(Page.MENU)

    // Pages that say what's connected change as controllers turn on and off.
    fun devicesChanged() {
        val now = connected()
        if (now == live) return
        live = now
        val fresh = if (page == Page.MENU || page == Page.CONTROLLERS)
            PadSetups.next(this, input.gamepads(), saved.all(), pairedKinds()) else null
        if (fresh != null) {
            chosen = fresh
            open(Page.SETUP)
        } else if (page == Page.SETUP && chosen?.descriptor !in now) open(Page.CONTROLLER)
        else if (page == Page.MENU || page == Page.CONTROLLERS || page == Page.CONTROLLER) open(page)
    }
    val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = devicesChanged()
        override fun onInputDeviceRemoved(id: Int) = devicesChanged()
        override fun onInputDeviceChanged(id: Int) = devicesChanged()
    }
    val observer = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) = resume()
        override fun onPause(owner: LifecycleOwner) { wizard?.dismiss(); tilt.stop(); active.stop(); feedback.stop() }
    }
    sheet.setOnShowListener {
        lifecycle.addObserver(observer)
        input.registerInputDeviceListener(devices, null)
    }
    sheet.setOnDismissListener {
        input.unregisterInputDeviceListener(devices)
        lifecycle.removeObserver(observer)
        wizard?.dismiss()
        active.stop()
        feedback.stop()
        tilt.stop()
        if (!isDestroyed && !isFinishing) done()
    }
    return sheet
}

private fun Sheet.addEntry(view: View) {
    control(view)
    (view.layoutParams as ViewGroup.MarginLayoutParams).topMargin = view.context.dp(6)
}
