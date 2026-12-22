package ai.antigem.theme

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A picture ready to draw behind the chat: the tiny copy for the soft look (always), the sharp picture (only while
 * Soften is off: it is the big one in memory, about 10 MB) and the picture's average colour (for [ChatWallpaper.minFade]).
 */
class WallpaperImage(val sharp: ImageBitmap?, val soft: ImageBitmap, val average: Color)

/** One choice for Android chat windows. An art ID selects the drawing independently of the app palette. */
object ChatWallpaper {
    const val AUTOMATIC = "automatic"
    const val NONE = "none"
    const val PICTURE = "picture"
    private const val KEY_SELECTION = "chat_wallpaper_selection"
    private const val KEY_HAS_PICTURE = "chat_wallpaper_has_picture"
    private const val KEY_ART_FADE = "chat_wallpaper_art_fade"
    private const val KEY_FADE = "chat_wallpaper_fade"
    private const val KEY_BLUR = "chat_wallpaper_blur"
    private const val FILE = "chat_wallpaper.jpg"
    private const val THEME_DIR = "theme_wallpapers"
    /** The tiny copy for the soft look: this many times smaller than the picture. */
    private const val SOFT_DIVISOR = 12
    /** Contrast the theme's text keeps against the picture's average under the fade (7: well above the usual 4.5, for the picture's brighter and darker spots). */
    private const val TARGET_CONTRAST = 7f
    /** A picture an AI hands to theme_mcp by link or inline: at most this big. */
    private const val MAX_DOWNLOAD = 20L * 1024 * 1024

    private var sp: SharedPreferences? = null
    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var selection by mutableStateOf(NONE)
        private set
    var artFade by mutableFloatStateOf(.1f)
        private set
    /** How much the theme's background covers the picture, 0..1 (raised to [minFade] when drawn). */
    var fade by mutableFloatStateOf(0.55f)
        private set
    var soften by mutableStateOf(true)
        private set
    private var loading: Job? = null
    var hasPicture by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    /** The user's picture; null while none is set or it is loading. */
    var userImage by mutableStateOf<WallpaperImage?>(null)
        private set
    /** The picture of the custom theme with this id (only the theme on screen is kept). */
    private var themeImage by mutableStateOf<Pair<String, WallpaperImage>?>(null)
    private var themeImageLoading: String? = null

    fun init(context: Context) {
        if (sp != null) return
        appContext = context.applicationContext
        val prefs = context.getSharedPreferences("anti_gem_sync_prefs", Context.MODE_PRIVATE)
        sp = prefs
        // A dormant standalone photo must never reappear just because the app was updated.
        hasPicture = prefs.getBoolean(KEY_HAS_PICTURE, false)
        selection = prefs.getString(KEY_SELECTION, null)?.takeIf {
            it == NONE || it == AUTOMATIC || (it == PICTURE && hasPicture) || themeHasArt(it)
        } ?: NONE
        artFade = prefs.getFloat(KEY_ART_FADE, .1f).coerceIn(0f, .95f)
        fade = prefs.getFloat(KEY_FADE, .55f).coerceIn(0f, .95f)
        soften = prefs.getBoolean(KEY_BLUR, true)
        if (selection == PICTURE) loadUser()
    }

    val scenes by lazy { BuiltInThemes.all.filter { themeHasArt(it.id) } }

    fun scene(dark: Boolean): AppTheme? {
        val id = when (selection) {
            NONE, PICTURE -> return null
            AUTOMATIC -> if (dark) "nebula" else "mountain_mist"
            else -> selection
        }
        return scenes.firstOrNull { it.id == id }
    }

    private fun userFile(): File? = appContext?.filesDir?.let { File(it, FILE) }
    private fun themeFile(themeId: String): File? =
        appContext?.filesDir?.let { File(File(it, THEME_DIR), themeId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg") }

    // ------------------------------------------------------------------------------------------------ pictures

    /** Reads a saved picture and makes it ready to draw (the sharp one only when [keepSharp]); null when unreadable. */
    private suspend fun readImage(f: File, keepSharp: Boolean): WallpaperImage? = withContext(Dispatchers.Default) {
        try {
            if (!f.isFile) return@withContext null
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return@withContext null
            val w = (bmp.width / SOFT_DIVISOR).coerceAtLeast(8)
            val h = (bmp.height / SOFT_DIVISOR).coerceAtLeast(8)
            // two steps down: each one averages its pixels (a smoother blur than one big step)
            val half = Bitmap.createScaledBitmap(bmp, (bmp.width / 3).coerceAtLeast(w), (bmp.height / 3).coerceAtLeast(h), true)
            val small = Bitmap.createScaledBitmap(half, w, h, true)
            if (half !== bmp && half !== small) half.recycle()
            val avg = averageOf(small)
            // the sharp picture stays only when it is drawn (Soften off); otherwise it is let go here
            val sharp = if (keepSharp) bmp.asImageBitmap() else {
                if (bmp !== small) bmp.recycle()
                null
            }
            WallpaperImage(sharp, small.asImageBitmap(), avg)
        } catch (_: Throwable) {
            // OutOfMemoryError included: no wallpaper beats a crash
            null
        }
    }

    private fun loadUser() {
        loading?.cancel()
        val f = userFile() ?: return
        loading = scope.launch {
            val img = readImage(f, keepSharp = !soften)
            if (img != null) {
                userImage = img
            } else if (userImage == null) {
                hasPicture = false
                select(NONE)
            }
        }
    }

    private fun averageOf(b: Bitmap): Color {
        var r = 0L
        var g = 0L
        var bl = 0L
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (c in px) {
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            bl += c and 0xFF
        }
        val n = px.size.coerceAtLeast(1)
        return Color((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
    }

    /** Decodes [uri] small and upright and writes it to [target] (atomically). False when it can't be read or saved. */
    private suspend fun saveFrom(context: Context, uri: Uri, target: File): Boolean {
        val bmp = ai.antigem.data.jarvis.JarvisAvatar.decodeSource(context, uri) ?: return false
        return withContext(Dispatchers.IO) {
            try {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".tmp")
                try {
                    tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) } && tmp.renameTo(target)
                } finally {
                    tmp.delete()
                }
            } catch (_: Throwable) {
                false
            } finally {
                bmp.recycle()
            }
        }
    }

    /** Keep the current picture until the replacement has both decoded and been committed.
     * The application owns this work so a picker return followed by rotation is safe. */
    fun setPicture(uri: Uri, onError: () -> Unit) {
        val context = appContext ?: return onError()
        val file = userFile() ?: return onError()
        if (saving) return
        saving = true
        scope.launch {
            val pending = File(file.parentFile, file.name + ".pending")
            try {
                val image = if (saveFrom(context, uri, pending)) readImage(pending, !soften) else null
                if (image == null || !withContext(Dispatchers.IO) { pending.renameTo(file) }) {
                    onError()
                    return@launch
                }
                loading?.cancel()
                userImage = image
                hasPicture = true
                select(PICTURE)
            } finally {
                withContext(Dispatchers.IO) { pending.delete() }
                saving = false
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ theme pictures

    /** The picture of the custom theme [t] when it has one and it is loaded; starts loading it otherwise. */
    fun themeImageOf(t: AppTheme): WallpaperImage? {
        if (t.wallpaper != AppTheme.WALLPAPER_IMAGE) return null
        themeImage?.let { (id, img) -> if (id == t.id) return img }
        if (themeImageLoading != t.id) {
            themeImageLoading = t.id
            scope.launch {
                val img = themeFile(t.id)?.let { readImage(it, keepSharp = !soften) }
                if (themeImageLoading == t.id) {
                    themeImageLoading = null
                    if (img != null) themeImage = t.id to img
                }
            }
        }
        return null
    }

    /**
     * Saves a picture as the custom theme [themeId]'s wallpaper, from [source]: an absolute path on this phone, an
     * http(s) link, or a data: URI (base64). An error message when it can't be used, null when saved.
     */
    suspend fun saveThemeImage(themeId: String, source: String): String? {
        val context = appContext ?: return "the app is not ready yet"
        val target = themeFile(themeId) ?: return "the app is not ready yet"
        val src = source.trim()
        var tmp: File? = null
        try {
            val uri: Uri = when {
                src.startsWith("http://") || src.startsWith("https://") -> {
                    val t = File(context.cacheDir, "theme_wallpaper_${System.nanoTime()}.img")
                    tmp = t
                    download(src, t)?.let { return it }
                    Uri.fromFile(t)
                }
                src.startsWith("data:") -> {
                    val comma = src.indexOf(',')
                    if (comma < 0 || !src.substring(0, comma).contains("base64")) return "a data: URI must be base64 (data:image/png;base64,...)"
                    val bytes = withContext(Dispatchers.Default) { android.util.Base64.decode(src.substring(comma + 1), android.util.Base64.DEFAULT) }
                    if (bytes.size > MAX_DOWNLOAD) return "the picture is too big (over 20 MB)"
                    val t = File(context.cacheDir, "theme_wallpaper_${System.nanoTime()}.img")
                    tmp = t
                    withContext(Dispatchers.IO) { t.writeBytes(bytes) }
                    Uri.fromFile(t)
                }
                src.startsWith("/") || src.startsWith("file://") -> {
                    val f = File(src.removePrefix("file://"))
                    if (!f.isFile) return "no file at $src (give a path on this phone, a link, or a data: URI)"
                    if (!f.canRead()) return "the app can't read $src: put the picture in AntiGem's home folder"
                    Uri.fromFile(f)
                }
                else -> return "wallpaper_image must be an absolute path on this phone, an http(s) link or a data: URI"
            }
            if (!saveFrom(context, uri, target)) return "that file is not a picture the phone can open"
            // the theme on screen shows the new picture at once
            withContext(Dispatchers.Main) {
                if (themeImage?.first == themeId) themeImage = null
                themeImageLoading = null
            }
            return null
        } catch (e: Throwable) {
            return "could not use the picture: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            tmp?.let { f -> withContext(Dispatchers.IO) { runCatching { f.delete() } } }
        }
    }

    /** Downloads [url] to [to] (an image, at most 20 MB); an error message, or null when done. */
    private suspend fun download(url: String, to: File): String? = withContext(Dispatchers.IO) {
        var conn: java.net.HttpURLConnection? = null
        try {
            conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "AntiGem")
            }
            val code = conn.responseCode
            if (code !in 200..299) return@withContext "the link answered HTTP $code"
            val type = conn.contentType.orEmpty()
            if (type.isNotBlank() && !type.startsWith("image/") && !type.startsWith("application/octet-stream")) {
                return@withContext "the link is not a picture ($type)"
            }
            if (conn.contentLengthLong > MAX_DOWNLOAD) return@withContext "the picture is too big (over 20 MB)"
            var total = 0L
            conn.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_DOWNLOAD) return@withContext "the picture is too big (over 20 MB)"
                        out.write(buf, 0, n)
                    }
                }
            }
            null
        } catch (e: Throwable) {
            "could not download the picture: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            conn?.disconnect()
        }
    }

    /** The file time of custom theme [themeId]'s picture (0 when it has none): a theme card draws a new one again. */
    suspend fun themeImageStamp(themeId: String): Long = withContext(Dispatchers.IO) {
        themeFile(themeId)?.let { f -> runCatching { f.lastModified() }.getOrDefault(0L) } ?: 0L
    }

    /**
     * A small copy of custom theme [t]'s own picture (its longest side at least [minSide] px, at most twice that) for
     * its card in the theme pickers; null when it has none or it can't be read. Read off the main thread; not kept
     * here (the card keeps its finished picture).
     */
    suspend fun themeThumbnail(t: AppTheme, minSide: Int = 320): ImageBitmap? {
        if (t.wallpaper != AppTheme.WALLPAPER_IMAGE) return null
        val f = themeFile(t.id) ?: return null
        return withContext(Dispatchers.IO) {
            try {
                if (!f.isFile) return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= minSide) sample *= 2
                BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            } catch (_: Throwable) {
                // OutOfMemoryError included: a plain card beats a crash
                null
            }
        }
    }

    /** Removes the custom theme [themeId]'s picture (the theme is deleted, or its wallpaper removed). */
    fun deleteThemeImage(themeId: String) {
        scope.launch {
            if (themeImage?.first == themeId) themeImage = null
            val f = themeFile(themeId) ?: return@launch
            withContext(Dispatchers.IO) { runCatching { f.delete() } }
        }
    }

    /** Copies theme [from]'s picture to theme [to] (duplicating a theme); false when there was none to copy. */
    suspend fun copyThemeImage(from: String, to: String): Boolean = withContext(Dispatchers.IO) {
        val a = themeFile(from) ?: return@withContext false
        val b = themeFile(to) ?: return@withContext false
        runCatching { if (a.isFile) { b.parentFile?.mkdirs(); a.copyTo(b, overwrite = true); true } else false }.getOrDefault(false)
    }

    // ------------------------------------------------------------------------------------------------ settings

    fun select(id: String) {
        if (id != PICTURE) {
            loading?.cancel()
            userImage = null
        }
        selection = id
        sp?.edit()?.putString(KEY_SELECTION, id)?.putBoolean(KEY_HAS_PICTURE, hasPicture)?.apply()
        if (id == PICTURE && userImage == null) loadUser()
    }

    fun changeFade(f: Float) {
        val value = f.coerceIn(0f, .95f)
        if (selection == PICTURE) {
            fade = value
            sp?.edit()?.putFloat(KEY_FADE, value)?.apply()
        } else {
            artFade = value
            sp?.edit()?.putFloat(KEY_ART_FADE, value)?.apply()
        }
    }

    fun changeSoften(on: Boolean) {
        soften = on
        sp?.edit()?.putBoolean(KEY_BLUR, on)?.apply()
        if (selection == PICTURE) loadUser()
    }

    /**
     * The thinnest fade that keeps [text] readable on [image] under a layer of [bg]: the text against the picture's
     * average colour mixed with the background reaches [wanted] ([TARGET_CONTRAST]), a sharp
     * picture a bit more still.
     */
    fun minFade(image: WallpaperImage?, bg: Color, text: Color, wanted: Float = TARGET_CONTRAST): Float {
        val avg = image?.average ?: return 0.6f
        val target = if (soften) wanted else wanted + 1.5f
        var a = 0f
        while (a < 0.95f) {
            if (contrast(text, bg.copy(alpha = a).compositeOver(avg)) >= target) return a
            a += 0.05f
        }
        return 0.95f
    }

    /** [minFade] for the user's picture. */
    fun minFade(bg: Color, text: Color): Float = minFade(userImage, bg, text)

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }
}
