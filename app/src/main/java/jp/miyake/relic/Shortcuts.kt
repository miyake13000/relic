package jp.miyake.relic

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.io.File

/** ゲームごとのホーム画面ショートカット */
object Shortcuts {

    fun gameIntent(context: Context, gameId: String): Intent =
        Intent(context, GameActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(GameActivity.EXTRA_GAME_ID, gameId)

    private fun info(context: Context, game: Game): ShortcutInfoCompat {
        val label = game.name.ifBlank { game.host }
        return ShortcutInfoCompat.Builder(context, game.id)
            .setShortLabel(label.take(25))
            .setLongLabel(label.take(50))
            .setIcon(icon(context, game))
            .setIntent(gameIntent(context, game.id))
            .build()
    }

    fun isPinSupported(context: Context): Boolean =
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** ホーム画面への追加をランチャーに依頼する（確認ダイアログはランチャー側が出す） */
    fun requestPin(context: Context, game: Game): Boolean =
        isPinSupported(context) && ShortcutManagerCompat.requestPinShortcut(context, info(context, game), null)

    /** 名前やアイコンが変わったとき、既に置いてあるショートカットを更新する */
    fun update(context: Context, game: Game) {
        runCatching { ShortcutManagerCompat.updateShortcuts(context, listOf(info(context, game))) }
    }

    /** ゲーム削除時。ホーム画面のショートカットは消せないので無効化する */
    fun disable(context: Context, gameId: String) {
        runCatching {
            ShortcutManagerCompat.disableShortcuts(context, listOf(gameId), "このゲームは削除されました")
        }
        iconFile(context, gameId).delete()
    }

    // ---- アイコン ----

    private fun iconFile(context: Context, gameId: String) = File(context.filesDir, "icons/$gameId.png")

    /** ページのファビコンを保存する（既存より大きいときだけ）。更新したら true */
    fun saveFavicon(context: Context, gameId: String, icon: Bitmap): Boolean {
        if (icon.width < 16 || icon.height < 16) return false
        val f = iconFile(context, gameId)
        if (f.exists()) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, opts)
            if (opts.outWidth >= icon.width) return false
        }
        f.parentFile?.mkdirs()
        return runCatching {
            f.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.isSuccess
    }

    /** ファビコンがあれば中央に、無ければゲーム名の頭文字を描いたアダプティブアイコン */
    private fun icon(context: Context, game: Game): IconCompat {
        val size = 432 // アダプティブアイコン（108dp）相当。中央 2/3 が安全領域
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val label = game.name.ifBlank { game.host }

        val favicon = iconFile(context, game.id).takeIf { it.exists() }
            ?.let { BitmapFactory.decodeFile(it.path) }

        if (favicon != null) {
            canvas.drawColor(Color.WHITE)
            val inner = size / 2
            val off = (size - inner) / 2
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(favicon, null, Rect(off, off, off + inner, off + inner), paint)
        } else {
            val hue = ((label.hashCode() % 360) + 360) % 360
            canvas.drawColor(Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.55f, 0.75f)))
            val ch = label.trim().firstOrNull()?.uppercase() ?: "?"
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = size * 0.38f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
            canvas.drawText(ch, size / 2f, y, paint)
        }
        return IconCompat.createWithAdaptiveBitmap(bmp)
    }
}
