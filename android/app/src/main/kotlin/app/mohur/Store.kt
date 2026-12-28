package app.mohur

import android.Manifest.permission.READ_SMS
import android.Manifest.permission.RECEIVE_SMS
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.edit
import app.mohur.core.DAY
import app.mohur.core.DailySpend
import app.mohur.core.Ledger
import app.mohur.core.LedgerFile
import app.mohur.core.ParseResult
import app.mohur.core.Parser
import app.mohur.core.RawAlert
import app.mohur.core.SampleData
import app.mohur.core.Senders
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException

class MohurApp : Application() {
    override fun onCreate() { super.onCreate(); Store.start(this) }
}

/** The one owner of the saved payments. Everything happens off the main thread, one change at a time. */
object Store {
    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val turn = Mutex()
    @Volatile private var looking: Job? = null
    private var ledger: Ledger? = null

    private val _book = MutableStateFlow(Book())
    val book = _book.asStateFlow()

    /** How many older texts are still being read. The screens stay usable meanwhile. */
    private val _older = MutableStateFlow(0)
    val older = _older.asStateFlow()
    val problem = MutableStateFlow<String?>(null)

    private val file get() = AtomicFile(File(app.filesDir, "ledger.json"))
    private val erased get() = File(app.filesDir, "erased.json")

    fun start(context: Context) { app = context; prefs = context.getSharedPreferences("mohur", Context.MODE_PRIVATE); scope.launch { open() } }

    // What the user chose

    /** The user said yes to reading bank texts, and has not switched it off or erased everything since. */
    var reads: Boolean
        get() = prefs.getBoolean("reads", false)
        set(on) { prefs.edit { putBoolean("reads", on) }; if (on) scan() }
    val mayRead get() = app.checkSelfPermission(READ_SMS) == PERMISSION_GRANTED && app.checkSelfPermission(RECEIVE_SMS) == PERMISSION_GRANTED

    /** Every text up to the last look has been read once. Until then each look starts from the beginning. */
    private var complete: Boolean
        get() = prefs.getBoolean("complete", false)
        set(on) = prefs.edit { putBoolean("complete", on) }
    private var lastLook: Long
        get() = prefs.getLong("lastLook", 0)
        set(at) = prefs.edit { putLong("lastLook", at) }

    // Loading and saving

    suspend fun open() = turn.withLock { opened(); Unit }

    private fun opened(): Ledger = ledger ?: load().also { ledger = it; publish(it) }

    private fun load(): Ledger {
        if (!file.baseFile.exists()) return Ledger()
        return try {
            Ledger(Ledger.json.decodeFromString<LedgerFile>(file.readFully().decodeToString())).let { if (it.isStale) it.apply { onlyBanks = !isSample }.reread() else it }
        } catch (e: SerializationException) {
            // Never written over: the payments may still be saved from it.
            val aside = File(app.filesDir, "ledger-unreadable-${System.currentTimeMillis()}.json")
            file.baseFile.copyTo(aside)
            problem.value = "Your saved payments could not be opened. They were kept in ${aside.name}."
            Ledger()
        }
    }

    private fun save(l: Ledger) {
        val f = file; val out = f.startWrite()
        try { out.write(Ledger.json.encodeToString(l.file()).encodeToByteArray()); f.finishWrite(out) } catch (e: IOException) { f.failWrite(out); throw e }
    }

    private fun publish(l: Ledger) {
        val now = System.currentTimeMillis()
        _book.value = Book.of(l, now)
        // Totals per day are all the widget ever gets to see.
        File(app.filesDir, "spend.json").writeText(Ledger.json.encodeToString(l.daily(now)))
        DailyWidget.refresh(app)
    }

    /** Works on a copy, so a failed save leaves everything as it was. Null means there was nothing to change. False when it could not be saved. */
    private suspend fun change(edit: (Ledger) -> Ledger?): Boolean = turn.withLock {
        val new = try { (edit(opened().copy()) ?: return@withLock true).also { save(it) } } catch (e: IOException) {
            problem.value = "Nothing was saved: ${e.localizedMessage}"
            return@withLock false
        }
        ledger = new; publish(new)
        true
    }

    fun edit(how: (Ledger) -> Unit) { scope.launch { change { how(it); it } } }

    /** A payment typed by hand is real, so it must not join the sample. */
    fun add(how: (Ledger) -> Unit) { scope.launch { change { old -> (if (old.isSample) Ledger() else old).also(how) } } }

    fun showSample() { scope.launch { change { Ledger().also { l -> l.isSample = true; l.ingest(SampleData.alerts(System.currentTimeMillis())) } } } }

    // Erasing, with a week to think again

    fun erase() {
        prefs.edit { putBoolean("readBefore", reads) }; reads = false
        scope.launch {
            // Whatever is still being read must not land in the empty book.
            looking?.cancelAndJoin(); complete = false; lastLook = 0
            change { old -> if (!old.isSample && old.txns.isNotEmpty()) erased.writeText(Ledger.json.encodeToString(old.file())); Ledger() }
        }
    }

    fun erasedAt(): Long? {
        if (!erased.exists()) return null
        val at = erased.lastModified()
        return if (System.currentTimeMillis() - at < 7 * DAY) at else { erased.delete(); null }
    }

    fun undoErase() {
        if (erasedAt() == null) return
        scope.launch {
            val old = try { Ledger(Ledger.json.decodeFromString<LedgerFile>(erased.readText())) } catch (e: Exception) { problem.value = "The erased payments could not be opened."; return@launch }
            if (!change { now -> (if (now.isSample) Ledger() else now).also { it.onlyBanks = true }.bringBack(old) }) return@launch
            erased.delete()
            // Reading was on, so it goes on again and picks up what came in between.
            if (prefs.getBoolean("readBefore", false) && mayRead) reads = true
        }
    }

    // Texts

    /** A bank the user picked because Mohur didn't know its sender. All its old texts are read too. */
    fun pick(code: String, on: Boolean) {
        scope.launch {
            change { it.picked = if (on) it.picked + code else it.picked - code; it }
            if (on) { looking?.join(); complete = false; scan() }
        }
    }

    /** One text, the moment it arrives. The app itself doesn't have to be open. */
    suspend fun received(alert: RawAlert) {
        if (!reads) return
        change { old -> fresh(old).also { it.ingest(alert) } }
    }

    private fun fresh(l: Ledger) = (if (l.isSample) Ledger().also { it.picked = l.picked } else l).also { it.onlyBanks = true }

    /**
     * Reads the inbox. The last weeks come first and show at once; everything older is read behind the screens
     * and joins when it is done. After the first time only what came since the last look is opened.
     */
    fun scan() {
        if (!reads || !mayRead || looking?.isActive == true) return
        looking = scope.launch {
            try { look() } catch (e: SecurityException) { problem.value = "Mohur is no longer allowed to read texts." } finally { _older.value = 0 }
        }
    }

    private suspend fun look() {
        val began = System.currentTimeMillis()
        open()
        val whole = !complete; val picked = ledger?.picked.orEmpty()
        // Who and when, for every text. Not what it says: only a bank's texts are opened after this.
        val heads = Inbox.heads(app, if (whole) 0 else lastLook - 2 * DAY).filter { Senders.knows(it.sender, picked) }
        val (recent, old) = heads.partition { !whole || it.date > began - 45 * DAY }
        val now = read(recent)
        val kept = change { l ->
            val new = fresh(l); val last = l.log.firstOrNull(); val sum = new.ingest(now.keys.toList()) { a -> now[a] ?: Parser.parse(a) }
            // Most looks find nothing new.
            new.takeIf { whole || sum.added + sum.merged > 0 || it.log.firstOrNull() != last }
        }
        if (!kept) return
        val shown = System.currentTimeMillis()
        if (old.isNotEmpty()) {
            _older.value = old.size
            val before = HashMap<RawAlert, ParseResult>(old.size * 2)
            for (part in old.chunked(800)) { before += read(part); _older.value = maxOf(1, old.size - before.size) }
            if (!change { l -> fresh(l).reread(before.keys.toList()) { a -> before[a] ?: Parser.parse(a) } }) return
        }
        complete = true; lastLook = began
        if (BuildConfig.DEBUG) Log.i("Mohur", "read ${recent.size} recent in ${shown - began} ms, ${old.size} older in ${System.currentTimeMillis() - shown} ms")
    }

    private suspend fun read(heads: List<Inbox.Head>): Map<RawAlert, ParseResult> = coroutineScope {
        heads.chunked(200).map { part -> async { Inbox.open(app, part).associateWith(Parser::parse) } }.awaitAll().fold(LinkedHashMap()) { all, some -> all.apply { putAll(some) } }
    }

    fun daily(context: Context): DailySpend? = File(context.filesDir, "spend.json").takeIf { it.exists() }?.let { runCatching { Ledger.json.decodeFromString<DailySpend>(it.readText()) }.getOrNull() }
}
