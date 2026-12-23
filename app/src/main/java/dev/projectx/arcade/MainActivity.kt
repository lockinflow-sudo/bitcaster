package dev.projectx.arcade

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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import android.hardware.display.DisplayManager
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var castKey: CastKey? = null
    private lateinit var top: LinearLayout
    private lateinit var empty: View
    private lateinit var carousel: SystemCarousel
    private lateinit var dock: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var addGame: View
    private lateinit var cancelSearch: View
    private lateinit var search: EditText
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
    private var board: Resin? = null
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = showTv()
        override fun onDisplayRemoved(id: Int) = showTv()
        override fun onDisplayChanged(id: Int) = showTv()
    }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importGames(it, false) }
    private val pickPs2 = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importGames(it, true) }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) lifecycleScope.launch {
            val used = withContext(Games.io) { runCatching { GameFolder.use(this@MainActivity, tree) } }
            if (used.isFailure) toast("Couldn’t use that folder. Try another one.")
            else {
                toast("Looking for games in ${GameFolder.name(this@MainActivity)}…")
                scanFolder()
            }
        }
    }

    /** Picked, shared or opened with BitCaster. */
    private fun importGames(uris: List<Uri>, ps2: Boolean = false) {
        if (uris.isNotEmpty()) lifecycleScope.launch {
            // A .cue sheet comes with its .bin tracks, so several files can be picked at once.
            val cancelled = AtomicBoolean()
            var dialog: AlertDialog? = null
            val result = try {
                withContext(Games.io) {
                    runCatching {
                        var last = ""
                        val added = uris.flatMap { uri ->
                            if (cancelled.get()) throw java.io.InterruptedIOException()
                            Games.import(this@MainActivity, uri, ps2) { phase, percent ->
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
                        val library = Games.list(this@MainActivity)
                        added.filter { it in library } to added.any { it !in library }
                    }
                }
            } finally {
                dialog?.dismiss()
            }
            result.exceptionOrNull()?.let {
                refresh()
                toast(when {
                    cancelled.get() -> "Import cancelled."
                    it is ImportTooLarge -> "That file is too large to import."
                    it is java.nio.file.FileAlreadyExistsException -> "A game with that name already exists."
                    it is InvalidPs2Image -> "Choose a PS2 ISO, CHD, CSO or homebrew ELF."
                    it is InvalidPspImage -> "Choose a PSP game ISO or a CSO v1 file."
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
                    0 -> toast(if (ps2) "Choose a PS2 .iso, .chd, .cso or .elf file." else if (BuildConfig.PSP) "For PSP, pick an .iso or .cso directly."
                        else "Pick a .nes, .gb, .gbc, .gba, .sfc, .smc, .cue, .bin, .chd, .pbp or .zip file.")
                    1 -> play(games.first())
                    else -> toast("Added ${games.size} games")
                }
            }
        }
    }

    /** Copies in new games from the games folder, if there is one. */
    private fun scanFolder() {
        if (GameFolder.uri(this) == null) return
        lifecycleScope.launch {
            val scan = withContext(Games.io) { GameFolder.scan(this@MainActivity) } ?: return@launch
            val games = withContext(Games.io) {
                val tracks = tracksIn(scan.added)
                scan.added.filter { it.name !in tracks }
            }
            if (scan.added.isNotEmpty()) refresh()
            when {
                scan.lost -> toast("BitCaster can no longer open your games folder. Choose it again in + Add.")
                scan.failed -> toast("Couldn’t add every game from the games folder. Check that there’s space.")
                scan.skipped > 0 -> toast("Skipped ${scan.skipped} files in the games folder that were too large or damaged.")
                games.size == 1 -> toast("Added ${games.first().nameWithoutExtension} from the games folder")
                games.size > 1 -> toast("Added ${games.size} games from the games folder")
            }
        }
    }

    private fun addOptions() {
        sheet = Sheet(this, "Add games").apply {
            option("Choose files", mint) { chooseFile() }
            val folder = GameFolder.name(this@MainActivity)
            if (folder == null) {
                item("Use a games folder", "Adds new games from it each time you open BitCaster", close = true) {
                    pickFolder.launch(null)
                }
            } else {
                item("Check $folder", "Adds games new to the folder", close = true) { scanFolder() }
                item("Change games folder", null, close = true) { pickFolder.launch(null) }
                item("Stop using $folder", "Games already added stay in the library", close = true) {
                    lifecycleScope.launch { withContext(Games.io) { GameFolder.forget(this@MainActivity) } }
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
        shelf.addView(count)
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
    }

    private fun header() = FrameLayout(this).apply {
        addView(ConsoleMark(context).apply { contentDescription = "BitCaster, Player 1" }, MATCH_PARENT, dp(48))
        addView(SettingsKey(context).apply {
            tap {
                val before = Skins.summary to Skins.color
                sheet = settings(TiltSensor(this@MainActivity), help = ::howToPlay, controller = ::useAsController,
                    restyle = { board?.redraw() }) {
                    requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(this@MainActivity))
                    // Panels, cartridges and keys take the new skin when the library is built again.
                    if (Skins.summary to Skins.color != before) recreate()
                }.also { it.show() }
            }
        }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END))
        addView(newCastKey(), FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END).apply { marginEnd = dp(44) })
    }

    private fun useAsController() {
        // The controller can run in its own process, which may hold an old copy of the setting.
        startActivity(Intent(this, ControllerActivity::class.java)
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
                addView(label("Choose a backup or homebrew game from your phone.", 15f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(9), dp(6), dp(19))
                })
                addView(hardwareKey("+  Add game", true).apply { tap { addOptions() } }, MATCH_PARENT, dp(54))
                addView(hardwareKey("Use this device as a gamepad").apply { tap { useAsController() } },
                    LinearLayout.LayoutParams(MATCH_PARENT, dp(50)).apply { topMargin = dp(8) })
                addView(label(if (BuildConfig.PS2) "Cartridges, discs, PS2 homebrew and ZIPs" else if (BuildConfig.PSP) ".nes   .gb   .gba   .sfc   .chd   .iso   .cso   .zip" else ".nes   .gb   .gbc   .gba   .sfc   .chd   .cue   .zip", 14f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(14), 0, 0)
                })
            })
        })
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

    override fun onStart() {
        super.onStart()
        // The setting may have changed in a game.
        requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(this))
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        showTv()
        refresh()
        scanFolder()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Sheets, the keyboard and other apps can leave the bars showing.
        if (hasFocus && split) hideBars()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("filter", filter?.name)
        outState.putString("query", search.text.toString())
        outState.putBoolean("searching", searching)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        displays.unregisterDisplayListener(listener)
        super.onStop()
    }

    override fun onDestroy() {
        sheet?.dismiss()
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
            option("Delete game", danger) { confirmDelete(game.files) }
            show()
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

    private fun confirmDelete(files: GameFiles) {
        sheet = Sheet(this, "Delete ${files.game.name}?", "This also deletes its saves.").apply {
            option("Cancel", mint) {}
            option("Delete", danger) {
                lifecycleScope.launch {
                    val result = withContext(Games.io) {
                        runCatching {
                            files.migrate(Games.list(this@MainActivity))
                            files.delete()
                        }
                    }
                    if (result.isFailure) toast("Couldn’t delete game.")
                    refresh()
                }
            }
            show()
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun chooseFile() {
        val types = arrayOf("*/*")
        if (!BuildConfig.PS2) return pick.launch(types)
        AlertDialog.Builder(this).setTitle("Add games")
            .setItems(arrayOf("PlayStation 2  ·  ISO, CHD, CSO, ELF", "Other systems")) { _, which ->
                (if (which == 0) pickPs2 else pick).launch(types)
            }.show()
    }
    private fun play(game: File, resume: Boolean = false) {
        if (searching) {
            filter = null
            setSearch(false)
        }
        startActivity(Intent(this, GameActivity::class.java)
            .putExtra(GameActivity.EXTRA_GAME, game.absolutePath)
            .putExtra(GameActivity.EXTRA_CONTINUE, resume))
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
        "4.  Choose your gamepad. Not in the list? Tap Show all Bluetooth devices.\n\n" +
        "Next time, just turn the gamepad on and it joins the game. " +
        "Gamepads you've used before also appear when you tap a player.\n\n" +
        "To take a gamepad out, tap its player, then Remove from game. " +
        "Remove old gamepads from the list in Settings → Controllers → Saved controllers."

private const val HELP_PHONE =
    "Both phones need BitCaster. The host runs the game. The other phone is the controller.\n\n" +
        "1.  On the controller phone, tap Use this device as a gamepad, then Start controller.\n" +
        "2.  On the host, start a game, then tap ••• → Controllers. Tap an empty player, such as P2, " +
        "then Use another phone.\n" +
        "3.  On the controller phone, tap Find host phone and choose the host. Then tap Use controller.\n\n" +
        "Next time, tap Reconnect on the controller phone.\n\n" +
        "Can't find it? On the controller phone tap Make visible. Then on the host tap the player, " +
        "Pair a new controller, then Show all Bluetooth devices.\n\n" +
        "Still won't connect? Some tablets only accept a phone they connect to themselves. " +
        "Open Bluetooth settings on the host and tap the controller phone's name."

private const val HELP_LINKED =
    "See the game on the controller phone's screen as well as the host. Sound stays on the host.\n\n" +
        "1.  Connect a phone as P2. See Phone as a controller.\n" +
        "2.  On the host, tap ••• → Controllers → Start Linked Play.\n" +
        "3.  Within a minute, tap Join Linked Play on the controller phone.\n\n" +
        "Both phones need Android 13 or newer and the same Wi-Fi network. " +
        "To stop, tap Stop Linked Play in the same place."
