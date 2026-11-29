package jp.miyake.relic

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * ゲーム一覧（アプリのアイコンから起動したときの画面）。
 * Chrome などの「共有」から URL を受け取ったときも、ここで登録する。
 */
class GameListActivity : AppCompatActivity() {

    private val store by lazy { GameStore(this) }
    private lateinit var adapter: ArrayAdapter<Game>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.app_name)

        adapter = object : ArrayAdapter<Game>(
            this, android.R.layout.simple_list_item_2, android.R.id.text1, mutableListOf(),
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val g = getItem(position)!!
                v.findViewById<TextView>(android.R.id.text1).text = g.name.ifBlank { g.host }
                v.findViewById<TextView>(android.R.id.text2).text = g.url
                return v
            }
        }

        val listView = ListView(this).apply {
            adapter = this@GameListActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> play(this@GameListActivity.adapter.getItem(pos)!!) }
            setOnItemLongClickListener { _, _, pos, _ ->
                showGameMenu(this@GameListActivity.adapter.getItem(pos)!!)
                true
            }
        }
        val empty = TextView(this).apply {
            text = "ゲームが登録されていません。\n右上の「追加」からゲームの URL を登録してください。\n\nブラウザの「共有」からこのアプリを選んで登録することもできます。"
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        setContentView(FrameLayout(this).apply {
            addView(listView)
            addView(empty)
        })
        listView.emptyView = empty

        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        adapter.clear()
        adapter.addAll(store.all())
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val url = Game.findUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
        if (url == null) {
            Toast.makeText(this, "共有された内容に URL が見つかりませんでした", Toast.LENGTH_LONG).show()
            return
        }
        // 共有のタイトル（多くのブラウザはページタイトルを入れる）を名前の候補にする
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.let { Game.nameFromTitle(it) }
        showEditDialog(null, presetUrl = url, presetName = subject)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_ADD, Menu.NONE, "追加")
            .setIcon(android.R.drawable.ic_input_add)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_ADD) {
            showEditDialog(null)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun play(game: Game) {
        startActivity(Shortcuts.gameIntent(this, game.id))
    }

    private fun showGameMenu(game: Game) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items += "遊ぶ" to { play(game) }
        items += "名前・URL を編集" to { showEditDialog(game) }
        items += "表示モード：${FitMode.label(game.mode)}" to {
            FitMode.showChooser(this, game.mode) { m -> store.save(game.copy(mode = m)); refresh() }
        }
        if (Shortcuts.isPinSupported(this)) {
            items += "ホーム画面に追加" to { Shortcuts.requestPin(this, game) }
        }
        items += "削除" to { confirmDelete(game) }

        AlertDialog.Builder(this)
            .setTitle(game.name.ifBlank { game.host })
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    private fun confirmDelete(game: Game) {
        AlertDialog.Builder(this)
            .setTitle("削除")
            .setMessage("「${game.name}」を一覧から削除しますか？\nホーム画面のショートカットは使えなくなります。")
            .setPositiveButton("削除") { _, _ ->
                store.delete(game.id)
                Shortcuts.disable(this, game.id)
                refresh()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    /** game == null なら新規追加 */
    private fun showEditDialog(game: Game?, presetUrl: String? = null, presetName: String? = null) {
        val nameInput = EditText(this).apply {
            hint = "名前（空欄ならページのタイトルを使用）"
            setSingleLine()
            setText(if (game != null && !game.nameAuto) game.name else presetName.orEmpty())
        }
        val urlInput = EditText(this).apply {
            hint = "https://…"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(game?.url ?: presetUrl.orEmpty())
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@GameListActivity).apply { text = "ゲームの URL" })
            addView(urlInput)
            addView(TextView(this@GameListActivity).apply { text = "名前"; setPadding(0, dp(12), 0, 0) })
            addView(nameInput)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (game == null) "ゲームを追加" else "ゲームを編集")
            .setView(form)
            .setPositiveButton("保存", null) // 入力チェックで閉じないよう、下で差し替える
            .setNegativeButton("キャンセル", null)
            .show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = Game.normalizeUrl(urlInput.text.toString())
            if (url == null) {
                urlInput.error = "http / https の URL を入力してください"
                return@setOnClickListener
            }
            val name = nameInput.text.toString().trim()
            val saved = if (game == null) {
                Game.create(url, name)
            } else {
                val auto = name.isEmpty()
                val base = game.copy(url = url, nameAuto = auto)
                if (auto) base.copy(name = Game.create(url, null).name) else base.copy(name = name)
            }
            store.save(saved)
            if (game != null) Shortcuts.update(this, saved)
            refresh()
            dialog.dismiss()
            if (game == null) {
                Toast.makeText(this, "追加しました。タップで起動、長押しでメニュー", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val MENU_ADD = 1
    }
}
