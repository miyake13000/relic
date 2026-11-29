package jp.miyake.relic

import android.content.Context
import android.net.Uri
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 拡大の表示モード（fit.js の mode） */
object FitMode {
    const val IFRAME = "iframe"
    const val CANVAS = "canvas"
    const val OFF = "off"
    const val DEFAULT = IFRAME

    val ALL = listOf(IFRAME, CANVAS, OFF)
    private val LABELS = mapOf(
        IFRAME to "ゲーム枠を拡大",
        CANVAS to "canvas を拡大",
        OFF to "拡大しない（通常表示）",
    )

    fun label(mode: String): String = LABELS[mode] ?: LABELS.getValue(DEFAULT)

    fun normalize(mode: String?): String = mode?.takeIf { it in ALL } ?: DEFAULT

    fun showChooser(context: Context, current: String, onPick: (String) -> Unit): AlertDialog =
        AlertDialog.Builder(context)
            .setTitle("表示モード")
            .setSingleChoiceItems(
                ALL.map { label(it) }.toTypedArray(),
                ALL.indexOf(normalize(current)),
            ) { d, which ->
                d.dismiss()
                onPick(ALL[which])
            }
            .show()
}

/** 登録したゲーム */
data class Game(
    val id: String,
    val name: String,
    val url: String,
    val mode: String = FitMode.DEFAULT,
    /** true の間は、ページのタイトルで名前を自動更新する */
    val nameAuto: Boolean = false,
) {
    private val uri: Uri get() = Uri.parse(url)

    /** 例: https://play.games.dmm.co.jp */
    val origin: String get() = originOf(uri)

    /** 例: /game/xxxx（末尾の / は除く。ルートなら "/"） */
    val pathPrefix: String get() = (uri.path ?: "").trimEnd('/').ifEmpty { "/" }

    val host: String get() = uri.host ?: url

    /** そのページがこのゲームのページか（拡大や戻るボタンの判定に使う） */
    fun matches(pageUrl: String?): Boolean {
        if (pageUrl.isNullOrEmpty()) return false
        val u = Uri.parse(pageUrl)
        return originOf(u) == origin && (u.path ?: "/").ifEmpty { "/" }.startsWith(pathPrefix)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("url", url)
        .put("mode", mode)
        .put("nameAuto", nameAuto)

    companion object {
        private fun originOf(u: Uri): String =
            "${u.scheme?.lowercase()}://${u.encodedAuthority?.lowercase()}"

        fun fromJson(o: JSONObject) = Game(
            id = o.getString("id"),
            name = o.optString("name"),
            url = o.getString("url"),
            mode = FitMode.normalize(o.optString("mode")),
            nameAuto = o.optBoolean("nameAuto"),
        )

        fun create(url: String, name: String?): Game {
            val n = name?.trim().orEmpty()
            val g = Game(id = UUID.randomUUID().toString(), name = n, url = url, nameAuto = n.isEmpty())
            return if (n.isEmpty()) g.copy(name = g.host) else g
        }

        /**
         * 入力された文字列を URL に整える。スキーム省略時は https。
         * http / https でホストがあるものだけ受け付ける（ドメインの制限はしない）。
         */
        fun normalizeUrl(input: String): String? {
            val t = input.trim()
            if (t.isEmpty()) return null
            val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) t else "https://$t"
            val u = Uri.parse(withScheme)
            val scheme = u.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (u.host.isNullOrEmpty()) return null
            return withScheme
        }

        /** 共有されたテキストから最初の URL を取り出す */
        fun findUrl(text: String?): String? =
            text?.let { Regex("""https?://\S+""").find(it)?.value }

        /**
         * ページタイトルからゲーム名を作る。
         * 「ゲーム名 - サイト名」「ゲーム名 | サイト名」の形が多いので先頭部分を使う
         * （DMM GAMES / FANZA GAMES もこの形）。
         */
        fun nameFromTitle(title: String): String {
            val t = title.trim()
            return t.split(" - ", " | ", " – ", " — ", "｜").first().trim().ifEmpty { t }
        }
    }
}

/** ゲーム一覧の保存先（SharedPreferences に JSON で保存） */
class GameStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("games", Context.MODE_PRIVATE)

    fun all(): List<Game> {
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).mapNotNull { i ->
            runCatching { Game.fromJson(arr.getJSONObject(i)) }.getOrNull()
        }
    }

    fun get(id: String?): Game? = id?.let { i -> all().find { it.id == i } }

    fun save(game: Game) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == game.id }
        if (i >= 0) list[i] = game else list += game
        write(list)
    }

    fun delete(id: String) = write(all().filterNot { it.id == id })

    private fun write(list: List<Game>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private companion object {
        const val KEY = "games"
    }
}
