package ai.antigem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** The drawn wallpaper of the theme [id], or null when it has none. */
private fun artOf(id: String): (DrawScope.() -> Unit)? = when (id) {
    // dark worlds
    "starry_night" -> DrawScope::starryNight
    "nebula" -> DrawScope::nebula
    "moonlit_lake" -> DrawScope::moonlitLake
    "ocean_dusk" -> DrawScope::oceanDusk
    "firefly_forest" -> DrawScope::fireflyForest
    "dune_night" -> DrawScope::duneNight
    "neon_skyline" -> DrawScope::neonSkyline
    "deep_sea" -> DrawScope::deepSea
    "ember_peaks" -> DrawScope::emberPeaks
    "winter_night" -> DrawScope::winterNight
    "twilight_peaks" -> DrawScope::twilightPeaks
    // light ones
    "mountain_mist" -> DrawScope::mountainMist
    "sunny_sky" -> DrawScope::sunnySky
    "green_meadow" -> DrawScope::greenMeadow
    "seaside" -> DrawScope::seaside
    "desert_dawn" -> DrawScope::desertDawn
    "lavender_fields" -> DrawScope::lavenderFields
    "autumn_leaves" -> DrawScope::autumnLeaves
    else -> null
}

/** Whether the built-in theme [id] has a drawn wallpaper. */
fun themeHasArt(id: String): Boolean = artOf(id) != null

/** The drawn wallpaper of [t]: the one it names ("art:<id>", a custom theme) or its own (a built-in theme). */
private fun artFor(t: AppTheme): (DrawScope.() -> Unit)? =
    t.wallpaper?.takeIf { it.startsWith(AppTheme.WALLPAPER_ART) }?.let { artOf(it.removePrefix(AppTheme.WALLPAPER_ART)) }
        ?: if (t.builtIn) artOf(t.id) else null

/** Whether [t] has a wallpaper of its own: a drawn one or (a custom theme) its own picture. The Themes page marks it. */
fun themeHasWallpaper(t: AppTheme): Boolean = artFor(t) != null || t.wallpaper == AppTheme.WALLPAPER_IMAGE

/** Compatibility for pages which still call the old background helpers. */
@Composable
fun hasThemeWallpaper(): Boolean = false

@Composable
fun chatPartBackground(): Color = MaterialTheme.colorScheme.surface

@Composable
fun Modifier.themeWallpaper(): Modifier = background(MaterialTheme.colorScheme.surface)

fun Modifier.terminalWallpaper(base: Color): Modifier = background(base)

/** Keep the art's own sky color. Only the fade and text use the chat palette. */
@Composable
internal fun chatWallpaperMinimumFade(): Float {
    val scheme = LocalChatScheme.current
    return when (ChatWallpaper.selection) {
        ChatWallpaper.NONE -> 0f
        ChatWallpaper.PICTURE -> ChatWallpaper.minFade(scheme.material.surface, scheme.material.onSurface)
        else -> if (ChatWallpaper.scene(scheme.theme.dark)?.dark == scheme.theme.dark) 0f else .65f
    }
}

/** The list and blank state record this before their content, so glass samples both.
 * Record the scene once at window height. The keyboard crops it without moving the horizon.
 * The Settings sample scales the same drawing into a smaller layer. */
@Composable
internal fun Modifier.chatWallpaper(previewFade: Float? = null): Modifier {
    val scheme = LocalChatScheme.current
    val base = scheme.material.surface
    val scene = ChatWallpaper.scene(scheme.theme.dark)
    val picture = if (ChatWallpaper.selection == ChatWallpaper.PICTURE) ChatWallpaper.userImage else null
    val image = picture?.let { if (ChatWallpaper.soften) it.soft else it.sharp ?: it.soft }
    if (scene == null && image == null) return if (previewFade != null) background(base) else this
    val fade = max(chatWallpaperMinimumFade(), previewFade ?: if (image == null) ChatWallpaper.artFade else ChatWallpaper.fade)
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val preview = previewFade != null
    val drawing = remember(scene, image, window, preview) {
        val art = scene?.let { artOf(it.id) }
        val sky = scene?.let { Color(it.colors.getValue("background").toInt()) }
        Modifier.drawWithCache {
            if (size.width < 1f || size.height < 1f) return@drawWithCache onDrawBehind {}
            val layer = obtainGraphicsLayer()
            layer.compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
            val height = if (preview) size.height.toInt() else maxOf(window.height, size.height.toInt())
            layer.record(size = IntSize(size.width.toInt(), height)) {
                if (image != null) {
                    pictureWallpaper(image, Color.Transparent, 0f)
                } else if (art != null && sky != null) {
                    drawRect(sky)
                    if (preview && window.width > 0) {
                        val factor = size.width / window.width
                        val original = size
                        scale(factor, factor, pivot = Offset.Zero) {
                            drawContext.size = Size(window.width.toFloat(), original.height / factor)
                            art()
                            drawContext.size = original
                        }
                    } else art()
                }
            }
            onDrawBehind {
                clipRect { drawLayer(layer) }
            }
        }
    }
    return then(drawing).background(base.copy(alpha = fade))
}

/**
 * A small preview of [t]'s drawn wallpaper on its own background (the wallpaper themes intro): the art at the screen's
 * size, scaled down to cover this element (clip it to its shape). Nothing for a theme without art.
 */
@Composable
fun Modifier.themeArtPreview(t: AppTheme): Modifier {
    val art = artFor(t) ?: return this
    val base = remember(t) { ThemeManager.schemeOf(t).background }
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val screen = with(density) { IntSize(config.screenWidthDp.dp.roundToPx().coerceAtLeast(1), config.screenHeightDp.dp.roundToPx().coerceAtLeast(1)) }
    return this.then(remember(t.id, screen, base) {
        Modifier.drawWithCache {
            val layer = obtainGraphicsLayer()
            layer.compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
            layer.record(size = screen) {
                drawRect(base)
                art()
            }
            val s = max(size.width / screen.width, size.height / screen.height)
            val dx = (size.width - screen.width * s) / 2f
            onDrawBehind {
                translate(left = dx, top = 0f) {
                    scale(s, s, pivot = Offset.Zero) { drawLayer(layer) }
                }
            }
        }
    })
}

// Scrolling through the gallery should leave worker threads free for the rest of the app.
private val thumbnailDispatcher by lazy { kotlinx.coroutines.Dispatchers.Default.limitedParallelism(2) }

/** Theme cards' finished wallpapers ("theme|source|colors|size" → picture): drawn once, then only copied. Up to 12 MB. */
private val cardWallpapers by lazy {
    object : android.util.LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
}

/** The last known file time of each custom theme's picture: a card shown again finds its picture at once. */
private val cardPictureStamps by lazy { java.util.concurrent.ConcurrentHashMap<String, Long>() }

/** Lets the theme cards' pictures go (the app is low on memory); they are drawn again when shown. */
fun trimThemeCardWallpapers() = cardWallpapers.evictAll()

/** Keep mounted thumbnails visible while a page slides out. Only a settled page starts new work. */
@Composable
fun Modifier.themeCardWallpaper(t: AppTheme, load: Boolean = true): Modifier {
    val art = artFor(t)
    if (art == null && t.wallpaper != AppTheme.WALLPAPER_IMAGE) return this
    val base = remember(t) {
        t.colors["background"]?.let { Color(it.toInt()) }
            ?: runCatching { ThemeManager.schemeOf(t).background }.getOrDefault(Color.Black)
    }
    val fade = t.wallpaperFade ?: 0.5f
    val density = androidx.compose.ui.platform.LocalDensity.current
    val screenWidth = with(density) { androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.toPx() }.coerceAtLeast(1f)
    // a custom picture's file time is part of the key: a new picture is drawn again (art never changes: 0)
    // Every step below is guarded: a card that can't get its wallpaper (any error, out of memory) stays a plain card,
    // it never takes the app down. Only coroutine cancellation (the card left the screen) is passed on, as it must be.
    val stamp = androidx.compose.runtime.produceState(if (art != null) 0L else cardPictureStamps[t.id] ?: -1L, t.id, t.wallpaper, load) {
        if (art == null && load) {
            try {
                value = ChatWallpaper.themeImageStamp(t.id).also { cardPictureStamps[t.id] = it }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }.value
    var cardSize by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
    // Limit bitmap size even on wide tablets. Keep the scene's aspect ratio when scaling.
    val target = remember(cardSize) {
        val longest = maxOf(cardSize.width, cardSize.height)
        if (longest <= 480) cardSize else IntSize(
            (cardSize.width * 480 / longest).coerceAtLeast(1),
            (cardSize.height * 480 / longest).coerceAtLeast(1)
        )
    }
    val key = "${t.id}|${t.wallpaper}|$stamp|${base.value}|$fade|$target|${screenWidth.toInt()}|${density.density}"
    // Hold the visible image locally so cache eviction cannot blank a mounted row.
    val thumbnail = remember(key) { androidx.compose.runtime.mutableStateOf(cardWallpapers.get(key)) }
    if (load && target.width > 0 && target.height > 0 && stamp >= 0) androidx.compose.runtime.LaunchedEffect(key) {
        try {
            if (thumbnail.value != null) return@LaunchedEffect
            val picture = if (art == null) ChatWallpaper.themeThumbnail(t) ?: return@LaunchedEffect else null
            val image = kotlinx.coroutines.withContext(thumbnailDispatcher) {
                renderCardWallpaper(target, density, base, art, picture, fade, screenWidth)
            }
            cardWallpapers.put(key, image)
            thumbnail.value = image
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            // A failed thumbnail still leaves the scene's base color and label.
        }
    }
    return this.onSizeChanged { cardSize = it }.drawBehind {
        val image = thumbnail.value
        if (image == null) drawRect(base)
        else drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

/**
 * The one full-window wallpaper picture the whole app shares (the chat, the sidebar, the terminal, Settings, Notes,
 * Private Space, the Network inspector, Files): drawn once on a background thread for the current theme / picture /
 * window size, then everything only copies it. One picture for all of them (one each would hold ~10 MB apiece).
 */
private object PageWallpaperCache {
    /** (what it was drawn for, the picture). */
    @Volatile
    var image: Pair<String, ImageBitmap>? = null
    /** What [image] was drawn for, as Compose state: what shows it draws again (the chat switches to it) when it is set. */
    val readyKey = androidx.compose.runtime.mutableStateOf<String?>(null)
    /** The app window's size, set by the chat ([themeWallpaper]): the size every user asks for. Zero until known. */
    val areaSize = androidx.compose.runtime.mutableStateOf(IntSize.Zero)
    private var pending: Pair<String, kotlinx.coroutines.Deferred<ImageBitmap?>>? = null
    /** The key last asked for: only its drawing is kept (guarded by this object's lock). */
    private var latest: String? = null
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** The picture for [key], drawn by [render] once however many pages ask at the same time; null when it failed. */
    @Synchronized
    fun request(key: String, render: () -> ImageBitmap): kotlinx.coroutines.Deferred<ImageBitmap?> {
        latest = key
        pending?.let { (k, d) -> if (k == key) return d }
        val job = scope.async {
            try {
                val picture = render()
                // kept only while it is still the one last asked for: a drawing for an older size or theme (the phone
                // turned twice, quickly) that ends after a newer one must not replace it
                val current = synchronized(this@PageWallpaperCache) {
                    (latest == key).also { if (it) image = key to picture }
                }
                if (current) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        if (image?.first == key) readyKey.value = key
                    }
                }
                picture.takeIf { current }
            } catch (_: Throwable) {
                // OutOfMemoryError included: the pages keep their plain background; the next page shown tries again
                synchronized(this@PageWallpaperCache) { if (pending?.first == key) pending = null }
                null
            }
        }
        pending = key to job
        return job
    }

    @Synchronized
    fun trim() {
        image = null
        pending = null
        // the chat goes back to drawing its own until the shared picture is drawn again (off the main thread)
        readyKey.value = null
    }
}

/** Lets the pages' shared wallpaper picture go (the app is low on memory); it is drawn again when a page shows. */
fun trimPageWallpaper() = PageWallpaperCache.trim()

/** Existing callers paint their opaque surface with chatPartBackground. */
@Suppress("UNUSED_PARAMETER")
fun Modifier.pageWallpaper(dense: Boolean = false): Modifier = this

/** The pages' shared wallpaper as a finished picture of [size], drawn on the calling (background) thread. */
private fun renderPageWallpaper(
    size: IntSize,
    density: androidx.compose.ui.unit.Density,
    base: Color,
    art: (DrawScope.() -> Unit)?,
    picture: ImageBitmap?,
    fade: Float
): ImageBitmap {
    val image = ImageBitmap(size.width, size.height)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
        density,
        androidx.compose.ui.unit.LayoutDirection.Ltr,
        androidx.compose.ui.graphics.Canvas(image),
        Size(size.width.toFloat(), size.height.toFloat())
    ) {
        drawRect(base)
        if (picture != null) pictureWallpaper(picture, base, fade) else art?.invoke(this)
    }
    return image
}

/** One card's wallpaper as a finished picture, drawn on the calling (background) thread. */
private fun renderCardWallpaper(
    size: IntSize,
    density: androidx.compose.ui.unit.Density,
    base: Color,
    art: (DrawScope.() -> Unit)?,
    picture: ImageBitmap?,
    fade: Float,
    screenWidth: Float
): ImageBitmap {
    val image = ImageBitmap(size.width, size.height)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
        density,
        androidx.compose.ui.unit.LayoutDirection.Ltr,
        androidx.compose.ui.graphics.Canvas(image),
        Size(size.width.toFloat(), size.height.toFloat())
    ) {
        drawRect(base)
        if (picture != null) {
            pictureWallpaper(picture, base, fade)
        } else if (art != null) {
            // the art drawn for a screen-wide area of the card's shape, then scaled down to the card
            val s = this.size.width / screenWidth
            val own = drawContext.size
            scale(s, s, pivot = Offset.Zero) {
                drawContext.size = Size(screenWidth, own.height / s)
                art()
                drawContext.size = own
            }
        }
    }
    return image
}

/** The picture filling the area (cropped to it, centered), then the theme's background over it at [fade]. */
private fun DrawScope.pictureWallpaper(image: ImageBitmap, base: Color, fade: Float) {
    val iw = image.width.toFloat()
    val ih = image.height.toFloat()
    val scale = max(size.width / iw, size.height / ih)
    val sw = (size.width / scale).coerceAtMost(iw)
    val sh = (size.height / scale).coerceAtMost(ih)
    drawImage(
        image,
        srcOffset = IntOffset(((iw - sw) / 2f).toInt(), ((ih - sh) / 2f).toInt()),
        srcSize = IntSize(sw.toInt().coerceAtLeast(1), sh.toInt().coerceAtLeast(1)),
        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        filterQuality = FilterQuality.High
    )
    if (fade > 0f) drawRect(base.copy(alpha = fade))
}

/** Starry Night: a faint Milky Way across a navy sky, stars of every size, a few bright ones and a crescent moon. */
private fun DrawScope.starryNight() {
    // a deeper sky at the top
    drawRect(Brush.verticalGradient(listOf(Color(0x40050816), Color.Transparent), endY = size.height * 0.5f))
    // the Milky Way: a soft band from bottom left to top right
    val band = size.minDimension * 0.32f
    rotate(-32f, center) {
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent, 0.5f to Color(0x1C9FB4FF), 1f to Color.Transparent,
                startY = center.y - band, endY = center.y + band
            ),
            topLeft = Offset(-size.width, center.y - band),
            size = Size(size.width * 3f, band * 2f)
        )
    }
    val rnd = java.util.Random(11)
    val area = size.width * size.height
    val count = (area / (34.dp.toPx() * 34.dp.toPx())).toInt().coerceIn(90, 320)
    val tints = listOf(Color.White, Color(0xFFDCE4FF), Color(0xFFFFF1D6))
    repeat(count) {
        val p = Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height)
        val r = (0.5f + rnd.nextFloat() * rnd.nextFloat() * 1.3f).dp.toPx()
        drawCircle(tints[rnd.nextInt(tints.size)].copy(alpha = 0.18f + rnd.nextFloat() * 0.45f), r, p)
    }
    // a few bright stars with a glow
    repeat(7) {
        val p = Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height)
        drawCircle(Brush.radialGradient(listOf(Color(0x40DCE4FF), Color.Transparent), p, 9.dp.toPx()), 9.dp.toPx(), p)
        drawCircle(Color.White.copy(alpha = 0.75f), 1.5.dp.toPx(), p)
    }
    // the crescent moon, below the top bar on the right, with a warm glow
    val mc = Offset(size.width * 0.80f, size.height * 0.17f)
    val mr = 22.dp.toPx()
    drawCircle(Brush.radialGradient(listOf(Color(0x2EFFE3A3), Color.Transparent), mc, mr * 3.2f), mr * 3.2f, mc)
    val moon = Path().apply {
        op(
            Path().apply { addOval(androidx.compose.ui.geometry.Rect(mc, mr)) },
            Path().apply { addOval(androidx.compose.ui.geometry.Rect(mc + Offset(mr * 0.48f, -mr * 0.22f), mr * 0.92f)) },
            PathOperation.Difference
        )
    }
    drawPath(moon, Color(0xFFFFE3A3).copy(alpha = 0.55f))
}

/** Ocean Dusk: a warm sunset glow at the top and layered waves at the bottom (the middle stays calm). */
private fun DrawScope.oceanDusk() {
    drawRect(
        Brush.radialGradient(
            listOf(Color(0x33FF8A65), Color(0x14F472B6), Color.Transparent),
            center = Offset(size.width * 0.5f, -size.height * 0.02f),
            radius = size.maxDimension * 0.6f
        )
    )
    // three waves, back to front: lighter and higher behind, deeper in front
    val waves = listOf(
        Triple(0.68f, Color(0x1A38BDF8), 0.0f),
        Triple(0.74f, Color(0x2214B8A6), 1.3f),
        Triple(0.80f, Color(0x2E0EA5E9), 2.4f)
    )
    for ((top, color, phase) in waves) {
        val y0 = size.height * top
        val amp = 9.dp.toPx()
        val len = size.width / 1.6f
        val path = Path().apply {
            moveTo(0f, size.height)
            lineTo(0f, y0)
            var x = 0f
            while (x <= size.width) {
                lineTo(x, y0 + amp * sin((x / len) * 2f * PI.toFloat() + phase))
                x += 6f
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, color)
    }
    // a few sparkles on the water
    val rnd = java.util.Random(5)
    repeat(26) {
        val p = Offset(rnd.nextFloat() * size.width, size.height * (0.70f + rnd.nextFloat() * 0.16f))
        drawCircle(Color(0xFFFFE0C2).copy(alpha = 0.10f + rnd.nextFloat() * 0.18f), (0.6f + rnd.nextFloat()).dp.toPx(), p)
    }
}

/** Mountain Mist: a pale sun and three misty mountain ridges at the bottom, fading into the sky. */
private fun DrawScope.mountainMist() {
    val sun = Offset(size.width * 0.76f, size.height * 0.22f)
    drawCircle(Brush.radialGradient(listOf(Color(0x40FFD89A), Color.Transparent), sun, 90.dp.toPx()), 90.dp.toPx(), sun)
    drawCircle(Color(0xFFFFE2B0).copy(alpha = 0.45f), 26.dp.toPx(), sun)
    val ridges = listOf(
        Triple(0.64f, Color(0xFF9FB3C8).copy(alpha = 0.22f), 21L),
        Triple(0.72f, Color(0xFF7F97B0).copy(alpha = 0.26f), 22L),
        Triple(0.80f, Color(0xFF5E7A96).copy(alpha = 0.30f), 23L)
    )
    for ((top, color, seed) in ridges) {
        val rnd = java.util.Random(seed)
        val base = size.height * top
        val path = Path().apply {
            moveTo(0f, size.height)
            var x = 0f
            lineTo(0f, base)
            while (x < size.width) {
                val w = (50f + rnd.nextFloat() * 70f).dp.toPx()
                val peak = base - (18f + rnd.nextFloat() * 46f).dp.toPx()
                lineTo(x + w * 0.5f, peak)
                lineTo(x + w, base - rnd.nextFloat() * 10.dp.toPx())
                x += w
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, color)
        // mist rising off the ridge
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Color(0x33F4F7FA), Color.Transparent), startY = base - 40.dp.toPx(), endY = base + 30.dp.toPx()),
            topLeft = Offset(0f, base - 40.dp.toPx()),
            size = Size(size.width, 70.dp.toPx())
        )
    }
}
