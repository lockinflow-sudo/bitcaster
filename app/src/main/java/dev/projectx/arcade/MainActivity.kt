package dev.projectx.arcade

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.addCallback
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var castKey: CastKey? = null
    private lateinit var top: LinearLayout
    private lateinit var empty: View
    private lateinit var firstNote: TextView
    private lateinit var folderKey: TextView
    private lateinit var carousel: SystemCarousel
    private lateinit var dock: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var addGame: View
    private lateinit var cancelSearch: View
    private lateinit var search: EditText
    private lateinit var shelfHeader: LinearLayout
    private lateinit var count: TextView
    private lateinit var noMatches: View
    private var searching = false
    private val compact get() = resources.configuration.screenHeightDp < 620
    /** Side by side in landscape, where height is short, so the system bars hide as they do in games. */
    private val split get() = resources.configuration.run {
        screenWidthDp >= 540 && (compact || screenWidthDp > screenHeightDp)
    }
    private val closeSearch by lazy { onBackPressedDispatcher.addCallback(this, false) { setSearch(false) } }
    private lateinit var list: ListView
    private val rows = Rows()
    private var library = emptyList<LibraryGame>()
    private var filter: Console? = null
    private var sheet: Sheet? = null
    /** Files waiting for the user to say which system they are for. Kept when the screen turns. */
    private var asking = emptyList<Uri>()
    private var storage: StorageSheet? = null
    private val pairing = ControllerPairing(this) { !isDestroyed }
    /** How many games didn't fit when the user was last told, so it isn't repeated each time the app opens. */
    private var toldOver = 0
    /** The game to save a copy of, while the user picks where. */
    private var copying: File? = null
    private val saveCopy = registerForActivityResult(ActivityResultContracts.CreateDocument(Storage.COPY_TYPE)) { target ->
        copyOut(target) { files, report -> Storage.copyOut(this, files.game, target!!, report) }
    }
    /** A .cue game is several files, so it goes in a folder. */
    private val saveCopies = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { target ->
        copyOut(target) { files, report -> Storage.copyOut(this, files, target!!, report) }
    }
    private var board: Resin? = null
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = showTv()
        override fun onDisplayRemoved(id: Int) = showTv()
        override fun onDisplayChanged(id: Int) = showTv()
    }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importGames(it) }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) lifecycleScope.launch {
            val used = withContext(Games.io) { runCatching { GameFolder.use(this@MainActivity, tree) } }
            if (used.isFailure) toast("Couldn’t use that folder. Try another one.")
            else {
                toast("Looking for games in the ${GameFolder.name(this@MainActivity)} folder…")
                showFolder()
                scanFolder()
            }
        }
    }

    /** Picked, shared or opened with BitCaster. */
    private fun importGames(uris: List<Uri>) {
        if (uris.isNotEmpty()) lifecycleScope.launch {
            asking = asking + uris
            val picked = chooseSystems(withContext(Games.io) { uris.map { Games.check(this@MainActivity, it) } })
            val room = picked.isNotEmpty() && roomFor(picked)
            asking = asking - uris.toSet()
            if (!room) return@launch
            // A .cue sheet comes with its .bin tracks, so several files can be picked at once.
            val cancelled = AtomicBoolean()
            val result = working(cancelled) { report ->
                val added = picked.flatMap { game ->
                    if (cancelled.get()) throw java.io.InterruptedIOException()
                    Games.import(this@MainActivity, game.uri, game.ps2 == true, report)
                }
                val library = Games.list(this@MainActivity)
                added.filter { it in library } to added.any { it !in library }
            }
            result.exceptionOrNull()?.let {
                refresh()
                toast(when {
                    cancelled.get() -> "Import cancelled."
                    it is ImportTooLarge -> "That file is too large to import."
                    it is java.nio.file.FileAlreadyExistsException -> "A game with that name already exists."
                    it is InvalidPs2Image -> "That PS2 game is damaged or in a format BitCaster can’t play."
                    it is InvalidPspImage -> if (BuildConfig.PS2) "Choose a PSP or PS2 game as an ISO or CSO v1 file."
                        else "Choose a PSP game ISO or a CSO v1 file."
                    else -> "Couldn’t import that file. Check the file and free space."
                })
                return@launch
            }
            val (games, tracks) = result.getOrThrow()
            if (games.isNotEmpty() || tracks) {
                filter = null
                setSearch(false)
            }
            refresh()
            val missing = games.firstOrNull { cue -> cueTracks(cue).any { !File(cue.parentFile, it).isFile } }
            when {
                missing != null -> toast("Also add the .bin files for ${missing.nameWithoutExtension}.")
                games.isEmpty() && tracks -> toast("Added the disc tracks.")
                else -> when (games.size) {
                    0 -> toast(if (BuildConfig.PS2) "No games found. Pick .iso, .cso and .elf files directly, not in a ZIP."
                        else if (BuildConfig.PSP) "For PSP, pick an .iso or .cso directly."
                        else "Pick a .nes, .gb, .gbc, .gba, .sfc, .smc, .cue, .bin, .chd, .pbp or .zip file.")
                    1 -> play(games.first())
                    else -> toast("Added ${games.size} games")
                }
            }
        }
    }

    /** Does [work] on [Games.io]. A dialog shows the progress it reports, with a button that stops it. */
    private suspend fun <T> working(cancelled: AtomicBoolean, work: ((String, Int) -> Unit) -> T): Result<T> {
        var dialog: AlertDialog? = null
        try {
            return withContext(Games.io) {
                runCatching {
                    var last = ""
                    work { phase, percent ->
                        coroutineContext.ensureActive()
                        if (cancelled.get()) throw java.io.InterruptedIOException()
                        val message = "$phase game" + if (percent >= 0) "  ·  $percent%" else "…"
                        if (last != message) runOnUiThread {
                            if (!isFinishing && !isDestroyed && !cancelled.get()) {
                                if (dialog == null) dialog = AlertDialog.Builder(this@MainActivity)
                                    .setMessage(message)
                                    .setNegativeButton("Cancel") { _, _ -> cancelled.set(true) }
                                    .setOnCancelListener { cancelled.set(true) }.show()
                                dialog?.setMessage(message)
                            }
                        }
                        last = message
                    }
                }
            }
        } finally {
            dialog?.dismiss()
        }
    }

    /** Asks before going over the space limit, if there is one. */
    private suspend fun roomFor(games: List<PickedGame>): Boolean {
        val limit = Storage.limit(this)
        if (limit == 0L) return true
        val left = limit - withContext(Games.io) { Storage.used(this@MainActivity) }
        val need = games.sumOf { it.size }
        if (need <= left) return true
        val answer = CompletableDeferred<Boolean>()
        sheet = Sheet(this, "This goes over your limit", (if (games.size == 1) "This file needs " else "These files need ") +
            "${Storage.size(this, need)}, but ${if (left > 0) "only ${Storage.size(this, left)}" else "nothing"} is left of your " +
            "${Storage.limitSize(this, limit)} limit.").apply {
            option("Free up space", mint) { answer.complete(false); showStorage() }
            option("Add anyway") { answer.complete(true) }
            option("Don’t add") { answer.complete(false) }
            setOnDismissListener { answer.complete(false) }
            show()
        }
        return answer.await()
    }

    /** Asks about each disc that could be for PlayStation or PS2, before anything is copied. Closing the question skips that file. */
    private suspend fun chooseSystems(games: List<PickedGame>): List<PickedGame> {
        val chosen = mutableListOf<PickedGame>()
        var left = games.count { it.ps2 == null }
        var all: Boolean? = null
        for (game in games) {
            if (game.ps2 != null) {
                chosen += game
                continue
            }
            if (all == null) {
                val answer = CompletableDeferred<Boolean?>()
                sheet = Sheet(this, "Which system is this for?", game.name).apply {
                    option("PlayStation") { answer.complete(false) }
                    option("PlayStation 2") { answer.complete(true) }
                    if (left > 1) {
                        option("PlayStation for all $left") { all = false; answer.complete(false) }
                        option("PlayStation 2 for all $left") { all = true; answer.complete(true) }
                    }
                    setOnDismissListener { answer.complete(null) }
                    show()
                }
                answer.await()?.let { chosen += game.copy(ps2 = it) }
            } else chosen += game.copy(ps2 = all)
            left--
        }
        return chosen
    }

    /** Copies in new games from the games folder, if there is one. */
    private fun scanFolder(asked: Boolean = false) {
        if (GameFolder.uri(this) == null) return
        lifecycleScope.launch {
            val scan = withContext(Games.io) { GameFolder.scan(this@MainActivity) } ?: return@launch
            val games = withContext(Games.io) {
                val tracks = tracksIn(scan.added)
                scan.added.filter { it.name !in tracks }
            }
            if (scan.added.isNotEmpty()) {
                refresh()
                if (storage?.isShowing == true) showStorage()
            }
            val toldOver = toldOver.also { toldOver = scan.over }
            when {
                scan.lost -> toast("BitCaster can no longer open your games folder. Choose it again in + Add.")
                scan.failed -> toast("Couldn’t add every game from the games folder. Check that there’s space.")
                scan.skipped > 0 -> toast("Skipped ${scan.skipped} files in the games folder that were too large or damaged.")
                scan.over > 0 && (asked || games.isNotEmpty() || scan.over != toldOver) ->
                    toast((if (games.isEmpty()) "" else "Added ${games.size}. ") + "${scan.over} more in the games folder " +
                        "would go over your ${Storage.limitSize(this@MainActivity, Storage.limit(this@MainActivity))} limit. See Settings → Storage.")
                games.size == 1 -> toast("Added ${games.first().nameWithoutExtension} from the games folder")
                games.size > 1 -> toast("Added ${games.size} games from the games folder")
                asked && scan.over == 0 -> toast("No new games in the ${GameFolder.name(this@MainActivity)} folder.")
            }
        }
    }

    private fun addOptions() {
        sheet = Sheet(this, "Add games").apply {
            option("Choose files", mint) { chooseFile() }
            val folder = GameFolder.name(this@MainActivity)
            if (folder == null) {
                item("Use a games folder", "Adds new games from it each time you open BitCaster", close = true) {
                    pickFolder.launch(GameFolder.start(this@MainActivity))
                }
            } else {
                item("Check $folder folder", "Adds any new games in it", close = true) { scanFolder(asked = true) }
                item("Change games folder", null, close = true) { pickFolder.launch(GameFolder.start(this@MainActivity)) }
                item("Stop using $folder folder", "Games already added stay in the library", close = true) {
                    lifecycleScope.launch {
                        withContext(Games.io) { GameFolder.forget(this@MainActivity) }
                        showFolder()
                    }
                }
            }
            show()
        }
    }

    /** A game shared to BitCaster, or opened with it from a file manager or a download. */
    private fun received(intent: Intent?): List<Uri> = when (intent?.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == ContentResolver.SCHEME_CONTENT }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        importGames(received(intent))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Skins.load(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        copying = savedInstanceState?.getString("copying")?.let(::File)
        filter = Console.entries.find { it.available && it.name == savedInstanceState?.getString("filter") }
        searching = savedInstanceState?.getBoolean("searching") == true
        val root = FrameLayout(this)
        val resin = Resin(this).also { board = it }
        root.addView(resin)
        val safe = FrameLayout(this)
        root.addView(safe)
        // The page fills the screen, up to a width that is still easy to scan.
        val screenW = resources.configuration.screenWidthDp
        val screenH = resources.configuration.screenHeightDp
        if (split) hideBars()
        val widest = dp(if (split) 1280 else 840)
        val page = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), widest)
                // Side by side, the carousel takes the height the header, search and tallest resume slot leave free.
                if (split) {
                    // The last 16dp keeps the panel inside the shell's rim.
                    val used = dp(48 + 48 + 8 + 24 + ContactStrip.rowHeight(Console.PLAYSTATION, 74) + 8 + 16)
                    val free = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom - used
                    val next = free.coerceIn(dp(82), dp(300))
                    if (carousel.layoutParams.height != next) {
                        carousel.layoutParams.height = next
                        carousel.requestLayout()
                    }
                }
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }.apply { orientation = LinearLayout.VERTICAL }
        if (split) page.orientation = LinearLayout.HORIZONTAL
        safe.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        ViewCompat.setOnApplyWindowInsetsListener(safe) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            // The same on both sides, so a camera cutout on one side doesn't push the page off centre.
            val side = maxOf(bars.left, bars.right)
            view.setPadding(side, bars.top, side, maxOf(bars.bottom, keyboard.bottom))
            // Keep the screw heads below the clock without resizing the board when the IME opens.
            val params = resin.layoutParams as FrameLayout.LayoutParams
            if (params.topMargin != bars.top) {
                params.topMargin = bars.top
                resin.layoutParams = params
            }
            // The sections sit inside the rim, between the corner screws, never on top of them.
            // Side by side, the page moves in from the edges to clear them, so it can use the full height.
            val inner = resources.displayMetrics.widthPixels - 2 * side
            val margin = side + (inner - minOf(inner, widest)) / 2
            val screws = dp(Shell.clear(view.screenCorner()).toInt())
            val edge = if (split) maxOf(dp(18), screws - margin) else dp(18)
            val clear = if (margin + edge >= screws) 0 else screws
            val bottom = if (keyboard.bottom > bars.bottom) dp(if (compact) 6 else 12)
                else maxOf(dp(if (compact) 6 else 12), clear - bars.bottom)
            page.setPadding(edge, maxOf(dp(if (compact) 4 else 12), clear), edge, bottom)
            insets
        }
        top = column().apply {
            background = housing()
            isFocusableInTouchMode = true
            setPadding(dp(10), 0, dp(10), dp(8))
        }
        // Centred top to bottom when it fits, and scrolls when it doesn't. Tall screens line it up with the shelf.
        if (split) page.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(FrameLayout(context).apply {
                addView(this@MainActivity.top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT,
                    if (compact) Gravity.CENTER_VERTICAL else Gravity.TOP))
            })
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        else page.addView(top)
        val shelf = column()
        page.addView(shelf, if (split) LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
            marginStart = dp(12)
        } else LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        empty = firstRun()
        shelf.addView(empty, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        top.addView(header())
        searchBar = searchTools(savedInstanceState?.getString("query").orEmpty())
        top.addView(searchBar)
        carousel = SystemCarousel(this) {
            filter = it
            showResults(true)
        }
        val carouselH = if (compact) 82 else (screenH / 5).coerceIn(112, if (screenW >= 600) 220 else 156)
        top.addView(carousel, LinearLayout.LayoutParams(MATCH_PARENT, dp(carouselH)).apply { topMargin = dp(8) })
        dock = column()
        top.addView(dock)
        count = label("", 16f, 0xffefedff.toInt(), true).apply {
            letterSpacing = .05f
            setPadding(dp(6), dp(10), 0, dp(6))
            isVisible = false
        }
        shelfHeader = LinearLayout(this).apply {
            isVisible = false
            gravity = Gravity.CENTER_VERTICAL
            addView(count, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(label("Play with a friend", 15f, mint, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(46)
                setPadding(dp(10), 0, dp(10), 0)
                tap { friends() }
            })
        }
        shelf.addView(shelfHeader)
        list = ListView(this).apply {
            divider = null
            // Rows fade out at the edges instead of looking cut off by the sections around them.
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(28))
            adapter = rows
            itemsCanFocus = true
            isVisible = false
        }
        shelf.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        noMatches = label("No matches  ·  Clear filters", 16f, mint, true).apply {
            background = housing()
            gravity = Gravity.CENTER
            isVisible = false
            tap { filter = null; setSearch(false) }
        }
        shelf.addView(noMatches, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        setContentView(root)
        if (searching) search.requestFocus() else top.requestFocus()
        // Only once: a recreated activity would add the shared game again.
        if (savedInstanceState == null) importGames(received(intent))
        else importGames(BundleCompat.getParcelableArrayList(savedInstanceState, "asking", Uri::class.java).orEmpty())
    }

    private fun header() = FrameLayout(this).apply {
        addView(ConsoleMark(context).also { it.lobby = lobby(); consoleMark = it }, MATCH_PARENT, dp(48))
        addView(SettingsKey(context).apply {
            tap {
                val before = Skins.summary to Skins.color
                sheet = settings(TiltSensor(this@MainActivity), help = ::howToPlay,
                    storage = ::showStorage, pair = { pairing.start() },
                    restyle = { board?.redraw() }) {
                    requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(this@MainActivity))
                    // Panels, cartridges and keys take the new skin when the library is built again.
                    if (Skins.summary to Skins.color != before) recreate()
                }.also { it.show() }
            }
        }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END))
        addView(newCastKey(), FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END).apply { marginEnd = dp(44) })
    }

    private fun friends() {
        sheet = Sheet(this, "Play with a friend").apply {
            val games = library.hostGames()
            if (games.isNotEmpty()) item("Host a game", "Choose a game on this device", R.drawable.seat_gamepad) {
                page("Host a game")
                back = { dismiss(); friends() }
                for (game in games) item(game.name, game.details + if (game.saved) " · Continue" else "") {
                    play(game.files.game, game.saved, friend = true)
                }
                option("Back") { friends() }
            }
            if (BuildConfig.LINKED_PLAY) item("Scan to join", "Scan your friend’s code on the same Wi-Fi",
                R.drawable.seat_phone, color = mint) { useAsController(scan = true) }
            item("Join over Bluetooth", "Find a host or reconnect", R.drawable.seat_bluetooth) {
                useAsController(scan = false)
            }
            item("Friend needs BitCaster?", if (BuildConfig.DEBUG) "Share the download link" else "Send the app or share the download link") {
                ShareApp.open(this@MainActivity)
            }
            option("Close") {}
            show()
        }
    }

    // Keep the originating menu behind setup. Cancel returns there, a completed session returns to the library.
    private val friendSetup = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) sheet?.dismiss()
    }

    private fun useAsController(scan: Boolean) {
        // The controller can run in its own process, which may hold an old copy of the setting.
        friendSetup.launch(Intent(this, ControllerActivity::class.java)
            .putExtra("scan", scan)
            .putExtra(ControllerActivity.EXTRA_ROTATE, AutoRotate.enabled(this)))
    }

    private fun howToPlay() {
        sheet = Sheet(this@MainActivity, "Help").apply {
            helpTopics(this)
            show()
        }
    }

    private fun helpTopics(dialog: Sheet): Unit = with(dialog) {
        back = null
        page("Help")
        item("Playing games", "Add games, pause, save and cast", R.drawable.seat_add) {
            helpPage(dialog, "Playing games", HELP_PLAYING)
        }
        item("Bluetooth controllers", "Pair a gamepad and pick a player", R.drawable.seat_gamepad) {
            helpPage(dialog, "Bluetooth controllers", HELP_CONTROLLERS)
        }
        item("Phone as a controller", "Use a second phone or tablet as a gamepad", R.drawable.seat_phone) {
            helpPage(dialog, "Phone as a controller", HELP_PHONE)
        }
        if (BuildConfig.LINKED_PLAY) item("Linked Play", "Show the game on the controller phone too", R.drawable.seat_tablet) {
            helpPage(dialog, "Linked Play", HELP_LINKED)
        }
        option("Got it", mint) {}
    }

    private fun helpPage(dialog: Sheet, title: String, text: String): Unit = with(dialog) {
        back = { helpTopics(dialog) }
        page(title)
        control(label(text, 15f).apply {
            setLineSpacing(0f, 1.25f)
            setPadding(dp(10), 0, dp(10), dp(10))
        })
        option("Back", close = false) { helpTopics(dialog) }
    }

    private fun newCastKey() = CastKey(this).apply {
        tap { tvOptions() }
        bind(Tv.find(this@MainActivity)?.name)
        castKey = this
    }

    private fun firstRun() = ScrollView(this).apply {
        isFillViewport = true
        isVisible = false
        addView(column().apply {
            gravity = Gravity.CENTER
            if (!compact) addView(EmptySlot(context), MATCH_PARENT,
                dp((resources.configuration.screenHeightDp / 3).coerceIn(140, 274)))
            addView(column().apply {
                gravity = Gravity.CENTER
                background = housing()
                setPadding(dp(18), dp(21), dp(18), dp(18))
                addView(label("Add your first game", 23f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
                firstNote = label("", 15f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(9), dp(6), dp(19))
                }
                addView(firstNote)
                addView(hardwareKey("+  Add game", true).apply { tap { addOptions() } }, MATCH_PARENT, dp(54))
                folderKey = hardwareKey("").apply {
                    tap { if (GameFolder.uri(this@MainActivity) == null) setUpFolder() else scanFolder(asked = true) }
                }
                addView(folderKey, LinearLayout.LayoutParams(MATCH_PARENT, dp(50)).apply { topMargin = dp(8) })
                addView(hardwareKey("Play with a friend").apply { tap { friends() } },
                    LinearLayout.LayoutParams(MATCH_PARENT, dp(50)).apply { topMargin = dp(8) })
                addView(label(if (BuildConfig.PS2) "Cartridges, discs, PS2 homebrew and ZIPs" else if (BuildConfig.PSP) ".nes   .gb   .gba   .sfc   .chd   .iso   .cso   .zip" else ".nes   .gb   .gbc   .gba   .sfc   .chd   .cue   .zip", 14f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(14), 0, 0)
                })
            })
        })
    }

    /** Says what to do next on the empty library: set up a games folder, or put games in it. */
    private fun showFolder() {
        val folder = GameFolder.name(this)
        firstNote.text = (if (folder == null) "Choose a backup or homebrew game, or set up a folder to put your games in. "
            else "Put games in your $folder folder and they’re added each time you open the app. ") +
            "BitCaster keeps its own copy. To save space you can delete the originals, but keep a backup somewhere else."
        folderKey.text = if (folder == null) "Set up games folder" else "Check $folder folder"
    }

    private fun setUpFolder() {
        lifecycleScope.launch { pickFolder.launch(withContext(Games.io) { GameFolder.create(this@MainActivity) }) }
    }

    private fun searchTools(initial: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val field = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = round(ti(0xff0b0a16.toInt()), 11, ti(0xff514e6b.toInt()))
        }
        addView(field, LinearLayout.LayoutParams(0, dp(48), 1f))
        field.addView(SearchKey(context).apply {
            contentDescription = "Search all games"
            tap { setSearch(true) }
        }, dp(38), dp(48))
        search = EditText(context).apply {
            hint = "Search all games"
            setHintTextColor(muted)
            setTextColor(Color.WHITE)
            textSize = 15f
            background = null
            setPadding(0, 0, dp(4), 0)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setText(initial)
            setSelection(text.length)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) { hideKeyboard(); true } else false
            }
            onFocusChangeListener = View.OnFocusChangeListener { _, focused ->
                if (focused && !searching) {
                    searching = true
                    showResults(true)
                }
            }
            doAfterTextChanged { if (searching) showResults(true) }
        }
        field.addView(search, LinearLayout.LayoutParams(0, dp(48), 1f))
        addGame = hardwareKey("+ Add", true).apply { tap { addOptions() } }
        addView(addGame,
            LinearLayout.LayoutParams(dp(78), dp(48)).apply { marginStart = dp(8) })
        cancelSearch = label("×", 26f, mint).apply {
            contentDescription = "Close search"
            gravity = Gravity.CENTER
            tap { setSearch(false) }
        }
        addView(cancelSearch, dp(48), dp(48))
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        top.requestFocus()
    }

    private fun setSearch(open: Boolean) {
        searching = open
        if (!open) {
            hideKeyboard()
            search.text.clear()
        }
        showResults(true)
        if (open) {
            search.requestFocus()
            search.post { getSystemService(InputMethodManager::class.java).showSoftInput(search, 0) }
        }
    }

    override fun onResume() {
        super.onResume()
        CarControls.phone(this)
    }

    override fun onPause() {
        CarControls.leave(this)
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        // The setting may have changed in a game.
        requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(this))
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        getSystemService(InputManager::class.java).registerInputDeviceListener(controllers, null)
        showPlayers()
        showTv()
        refresh()
        scanFolder()
    }

    // Before a game, a controller paired with the phone uses the dashboard's list of games.
    @SuppressLint("RestrictedApi") // A public Activity method. AndroidX only restricts its own override.
    override fun dispatchKeyEvent(event: KeyEvent) =
        CarScreenActivity.active?.gamepad(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent) =
        CarScreenActivity.active?.gamepad(event) == true || super.dispatchGenericMotionEvent(event)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Also after a game on Android Auto, which this screen stays open behind.
        if (hasFocus) showPlayers()
        // Sheets, the keyboard and other apps can leave the bars showing.
        if (hasFocus && split) hideBars()
        if (hasFocus) offerSetup()
    }

    private var consoleMark: ConsoleMark? = null
    private fun showPlayers() { consoleMark?.lobby = lobby() }

    private val controllers = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) { showPlayers(); offerSetup() }
        override fun onInputDeviceRemoved(id: Int) = showPlayers()
        override fun onInputDeviceChanged(id: Int) = showPlayers()
    }

    /** A controller used for the first time. Anything already open comes first, and focus returns here after it. */
    private fun offerSetup() {
        if (!hasWindowFocus()) return
        val entry = PadSetups.next(this, getSystemService(InputManager::class.java).gamepads(),
            SavedControllers(this).all(), pairedKinds()) ?: return
        sheet = newController(this, entry) {}.apply { show() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("filter", filter?.name)
        outState.putString("query", search.text.toString())
        outState.putBoolean("searching", searching)
        outState.putString("copying", copying?.path)
        outState.putParcelableArrayList("asking", ArrayList(asking))
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        displays.unregisterDisplayListener(listener)
        getSystemService(InputManager::class.java).unregisterInputDeviceListener(controllers)
        super.onStop()
    }

    override fun onDestroy() {
        sheet?.dismiss()
        storage?.dismiss()
        super.onDestroy()
    }

    private fun showTv() { castKey?.bind(Tv.find(this)?.name) }

    private fun tvOptions() {
        val tv = Tv.find(this) ?: return Tv.openCastSettings(this)
        sheet = Sheet(this, tv.name, "The game plays on your TV. This phone is your controller.").apply {
            option("Stop casting", mint) { lifecycleScope.launch { Tv.stop(this@MainActivity, tv) } }
            option("Cast settings") { Tv.openCastSettings(this@MainActivity) }
            show()
        }
    }

    private fun refresh() {
        lifecycleScope.launch {
            library = withContext(Games.io) {
                Games.list(this@MainActivity).map { LibraryGame(Games.files(this@MainActivity, it)) }
            }
            if (library.isEmpty()) filter = null
            if (library.isEmpty() && searching) setSearch(false)
            showResults(false)
        }
    }

    private fun showResults(resetScroll: Boolean) {
        val result = library.page(filter, if (searching) search.text.toString() else null)
        val hasGames = library.isNotEmpty()
        empty.isVisible = !hasGames
        if (!hasGames) showFolder()
        searchBar.isVisible = hasGames
        addGame.isVisible = !searching
        cancelSearch.isVisible = searching
        carousel.isVisible = hasGames && !searching
        carousel.bind(filter)
        closeSearch.isEnabled = searching
        dock.removeAllViews()
        result.resume?.let { game ->
            dock.addView(label("PRESS TO RESUME", 11f, mint, true).apply {
                typeface = Typeface.MONOSPACE
                letterSpacing = .10f
                gravity = Gravity.CENTER
            }, MATCH_PARENT, dp(24))
            dock.addView(ContactStrip(this, resume = true).apply {
                bind(game, { play(game.files.game, true) }, { gameOptions(game) })
            }, MATCH_PARENT, dp(ContactStrip.rowHeight(game.console, 74)))
        }
        shelfHeader.isVisible = hasGames
        count.isVisible = hasGames
        count.text = getString(if (searching) R.string.search_count else R.string.library_count, result.shelf.size)
        noMatches.isVisible = hasGames && result.shelf.isEmpty() && result.resume == null
        list.isVisible = result.shelf.isNotEmpty()
        rows.games = result.shelf
        rows.notifyDataSetChanged()
        if (resetScroll) list.setSelection(0)
    }

    private fun gameOptions(game: LibraryGame) {
        sheet = Sheet(this, game.files.game.name, game.console.label).apply {
            if (game.saved) option("Continue", mint) { play(game.files.game, true) }
            option("Play game", if (game.saved) Color.WHITE else mint) { play(game.files.game) }
            // Continues saved progress, so inviting someone never starts the game over.
            if (!game.console.handheld) item("Host this game", "Invite a friend to join on another phone") { play(game.files.game, game.saved, friend = true) }
            moveTarget(game.files.game)?.let { target ->
                item("Move to ${target.label}", if (game.saved) "Its ${game.console.label} saves won’t carry over" else null, close = true) {
                    moveGame(game, target)
                }
            }
            option("Delete game", danger) { confirmDelete(game) }
            show()
        }
    }

    /** The other system a .chd could be for, or null when there is no doubt. */
    private fun moveTarget(game: File): Console? {
        if (!BuildConfig.PS2 || !game.extension.equals("chd", true)) return null
        val ps2 = DiscCheck.isPs2(game.name) { game.inputStream() }
        return when (Console.forFile(game)) {
            Console.PLAYSTATION -> Console.PS2.takeIf { ps2 != false }
            Console.PS2 -> Console.PLAYSTATION.takeIf { ps2 == null }
            else -> null
        }
    }

    private fun moveGame(game: LibraryGame, target: Console) {
        lifecycleScope.launch {
            val result = withContext(Games.io) { runCatching { moveDisc(Games.dir(this@MainActivity), game.files.game) } }
            refresh()
            toast(when (result.exceptionOrNull()) {
                null -> "Moved to ${target.label}."
                is java.nio.file.FileAlreadyExistsException -> "${target.label} already has a game with that name."
                else -> "Couldn’t move game."
            })
        }
    }

    /** Recycle the visible cartridge spines. The resume slot uses the same hardware. */
    private inner class Rows : BaseAdapter() {
        var games = emptyList<LibraryGame>()
        override fun getCount() = games.size
        override fun getItem(position: Int) = games[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun isEnabled(position: Int) = false
        override fun areAllItemsEnabled() = false
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val game = getItem(position)
            val strip = convertView as? ContactStrip ?: ContactStrip(this@MainActivity).apply {
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, dp(81))
            }
            strip.layoutParams.height = dp(ContactStrip.rowHeight(game.console, 81))
            strip.bind(game, { play(game.files.game) }, { gameOptions(game) })
            return strip
        }
    }

    /** The game may be the user's only copy, so the warning says so and offers to save it first. */
    private fun confirmDelete(game: LibraryGame, copied: Boolean = false) {
        lifecycleScope.launch {
            val size = withContext(Games.io) { measure(listOf(game)).single().total }
            sheet = Sheet(this@MainActivity, "Delete ${game.title}?",
                "This frees ${Storage.size(this@MainActivity, size)} by deleting BitCaster’s copy and your saves. " +
                    if (copied) "The copy you saved has the game but not your saves."
                    else "If you no longer have the original file, you’ll need to get the game again.").apply {
                option("Cancel", mint) {}
                if (!copied) option("Save a copy first") {
                    copying = game.files.game
                    if (cueTracks(game.files.game).isEmpty()) saveCopy.launch(game.files.game.name)
                    else {
                        toast("This game has several files. Choose a folder to save them in.")
                        saveCopies.launch(GameFolder.start(this@MainActivity))
                    }
                }
                option("Delete game and saves", danger) { delete(game.files) }
                show()
            }
        }
    }

    private fun copyOut(target: Uri?, copy: (GameFiles, (String, Int) -> Unit) -> Unit) {
        val game = copying ?: return
        copying = null
        if (target == null) return
        lifecycleScope.launch {
            val cancelled = AtomicBoolean()
            val files = Games.files(this@MainActivity, game)
            val result = working(cancelled) { report ->
                copy(files, report)
                runCatching { GameFolder.ignore(this@MainActivity, files.parts()) }
            }
            if (result.isSuccess) {
                toast("Copy saved.")
                confirmDelete(LibraryGame(files), copied = true)
            } else toast(if (cancelled.get()) "Copy cancelled. Nothing was deleted."
                else "Couldn’t save a copy. Nothing was deleted. Check that there’s space.")
        }
    }

    private fun delete(files: GameFiles) {
        lifecycleScope.launch {
            val result = withContext(Games.io) {
                runCatching {
                    files.migrate(Games.list(this@MainActivity))
                    files.delete()
                }
            }
            if (result.isFailure) toast("Couldn’t delete game.")
            refresh()
            if (storage?.isShowing == true) showStorage()
        }
    }

    /** Opens Storage, or updates it if it is open. */
    private fun showStorage() {
        lifecycleScope.launch {
            val (games, free) = withContext(Games.io) { Storage.measure(this@MainActivity) to Storage.free(this@MainActivity) }
            val open = storage?.takeIf { it.isShowing }
                ?: StorageSheet(this@MainActivity, { confirmDelete(it) }, { scanFolder() }).also { storage = it }
            open.show(games, free)
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun chooseFile() = pick.launch(arrayOf("*/*"))
    private fun play(game: File, resume: Boolean = false, friend: Boolean = false) {
        if (searching) {
            filter = null
            setSearch(false)
        }
        val screen = CarScreenActivity.active
        val launch = Intent(this, GameActivity::class.java)
            .putExtra(GameActivity.EXTRA_CAR, screen != null)
            .putExtra(GameActivity.EXTRA_GAME, game.absolutePath)
            .putExtra(GameActivity.EXTRA_CONTINUE, resume)
            .putExtra(GameActivity.EXTRA_FRIEND, friend)
        if (friend && screen == null) friendSetup.launch(launch) else (screen ?: this).startActivity(launch)
    }
}

private const val HELP_PLAYING =
    "1.  Tap + Add and choose a backup or homebrew game. A ZIP can hold several games. " +
        "Or choose a games folder, and BitCaster adds new games from it each time you open it. " +
        "You can also share a game to BitCaster from another app.\n" +
        "2.  Swipe the controllers to pick a system. Search finds games on every system.\n" +
        "3.  Tap a cartridge on the shelf to start. The top cartridge resumes your last game.\n" +
        "4.  Tap ••• or press Back to pause. Leaving the app keeps your place. Tap Save to keep a copy you can load later.\n\n" +
        "Tap the cast icon, here or above the game, to play on your TV. This phone becomes the controller."

private const val HELP_CONTROLLERS =
    "1.  Turn on the gamepad and put it in pairing mode.\n" +
        "2.  In a game, tap ••• then Controllers.\n" +
        "3.  Tap a player, then Pair a new controller.\n" +
        "4.  Choose your gamepad. Not in the list? Tap Show all Bluetooth devices.\n" +
        "5.  Choose its button layout, then press each button it asks for.\n\n" +
        "Press Select and Start together to pause. They may be marked − and +. " +
        "A snapshot button works too.\n\n" +
        "Next time, just turn the gamepad on and it joins the game. " +
        "Gamepads you've used before also appear when you tap a player.\n\n" +
        "To take a gamepad out, tap its player, then Remove from game. " +
        "Settings → Controllers shows what's connected, tests its buttons and forgets old gamepads."

private val HELP_PHONE =
    "Open Play with a friend on both phones. Choose Host a game on the phone with the game, or tap ⋮ → Host this game.\n\n" +
        (if (BuildConfig.LINKED_PLAY) "On the same Wi-Fi, choose Scan to join on the other phone. Pick Linked Play or Gamepad only. For Bluetooth, tap Use Bluetooth instead on the host.\n\n" else "") +
        "For Bluetooth, choose Join over Bluetooth → Find host phone or Reconnect on the other phone. Confirm the host before sending controls.\n\n" +
        "Already playing? Tap the player number, an empty player, then Invite a friend."

private const val HELP_LINKED =
    "Open Play with a friend on both phones on the same Wi-Fi. Host a game on one phone. On the other, choose Scan to join → Linked Play. Sound stays on the host.\n\n" +
        "As P2, tap ••• to switch between Linked Play and Gamepad only. Both phones need the latest Linked Play build.\n\n" +
        "With Bluetooth controls, the host can choose Controllers → Start Linked Play. P2 then accepts the invitation."
