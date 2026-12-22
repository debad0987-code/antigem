package ai.antigem.ui.components

import ai.antigem.domain.model.ChatAttachment
import ai.antigem.i18n.L
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Tiles shown before the rest of the pictures fold into a "+N" tile. */
private const val MAX_TILES = 4

/** Thumbnails are loaded at this size (a long chat of screenshots stays smooth); the viewer loads them whole. */
private const val THUMB_PX = 480

/** How long a tile waits on a pending full-detail fetch before offering a manual retry. */
private const val DETAIL_TIMEOUT_MS = 12_000L

/**
 * A tool's pictures, drawn like pictures in a reply: one is shown whole (no cropping) up to the height a reply's
 * picture gets; several make a grid of two columns with their names, the rest behind a "+N" tile. A tap opens the
 * picture; several open in a viewer to swipe through.
 */
@Composable
internal fun ToolPictures(
    images: List<ChatAttachment>,
    names: List<String>,
    folder: String?,
    modifier: Modifier = Modifier,
    detailPending: Boolean = false,
    onRetryDetail: (() -> Unit)? = null
) {
    if (images.isEmpty()) return
    var viewerAt by remember { mutableStateOf<Int?>(null) }
    var single by remember { mutableStateOf<String?>(null) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)

    Column(modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (images.size == 1) {
            PictureTile(images[0], names[0], whole = true, detailPending = detailPending, onRetryDetail = onRetryDetail, onOpen = { single = it })
        } else {
            // several from one folder: the folder once, the tiles show names only
            folder?.let {
                Text(it, fontSize = 10.5.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
            }
            val shown = if (images.size > MAX_TILES) MAX_TILES - 1 else images.size
            val tiles = (0 until shown).toList() + if (images.size > MAX_TILES) listOf(-1) else emptyList()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tiles.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { i ->
                            Column(Modifier.weight(1f)) {
                                if (i >= 0) {
                                    PictureTile(images[i], names[i], whole = false, detailPending = detailPending, onRetryDetail = onRetryDetail, onOpen = { viewerAt = i })
                                    Text(names[i], fontSize = 10.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                                } else {
                                    MoreTile(images[shown], images.size - shown) { viewerAt = shown }
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    single?.let { url -> FullScreenImageDialog(imageUrl = url, title = names.firstOrNull().orEmpty(), onDismiss = { single = null }) }
    viewerAt?.let { start -> ToolPicturesViewer(images, names, start, onDismiss = { viewerAt = null }) }
}

/** One picture: whole (a single one, like in a reply) or a cropped tile; loads while detail is pending and retries cleanly. */
@Composable
private fun PictureTile(
    image: ChatAttachment,
    name: String,
    whole: Boolean,
    detailPending: Boolean,
    onRetryDetail: (() -> Unit)?,
    onOpen: (String) -> Unit
) {
    val hasSource = remember(image.localUri, image.url, image.path, image.base64) {
        attachmentRawUri(image, includeData = true).isNotBlank()
    }
    var failed by remember(image.id, image.localUri, image.url, image.path, image.base64) { mutableStateOf(false) }
    var retryCount by remember(image.id, image.localUri, image.url, image.path, image.base64) { mutableIntStateOf(0) }
    var timedOut by remember(image.id, detailPending, retryCount) { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (whole) 12.dp else 10.dp)
    val tileHeight = if (whole) 72.dp else 110.dp

    if (detailPending && (!hasSource || failed) && !timedOut) {
        LaunchedEffect(image.id, retryCount) {
            delay(DETAIL_TIMEOUT_MS)
            timedOut = true
        }
        LoadingPictureTile(tileHeight, shape)
        return
    }

    if (!hasSource || failed) {
        UnavailableTile(name, tileHeight, shape) {
            timedOut = false
            failed = false
            retryCount++
            if (detailPending) onRetryDetail?.invoke()
        }
        return
    }

    val frame = Modifier
        .fillMaxWidth()
        .clip(shape)
        .border(BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)), shape)
    key(retryCount) {
        if (whole) {
            Box(frame.heightIn(min = 72.dp, max = 340.dp), contentAlignment = Alignment.Center) {
                UserMessageImageItem(
                    attachment = image,
                    // while it is fetched or decoded: a light frame as high as the empty one was (nothing jumps)
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                    contentScale = ContentScale.Fit,
                    imageModifier = Modifier.fillMaxWidth(),
                    onFailed = { failed = true },
                    onImageClick = onOpen
                )
            }
        } else {
            UserMessageImageItem(
                attachment = image,
                modifier = frame.height(110.dp),
                sizePx = THUMB_PX,
                onFailed = { failed = true },
                onImageClick = { onOpen(it) }
            )
        }
    }
}

@Composable
private fun LoadingPictureTile(height: androidx.compose.ui.unit.Dp, shape: RoundedCornerShape) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
        Spacer(Modifier.size(8.dp))
        Text(
            L.components.agentToolCallCard.loadingImage,
            fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UnavailableTile(
    name: String,
    height: androidx.compose.ui.unit.Dp,
    shape: RoundedCornerShape = RoundedCornerShape(10.dp),
    onRetry: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .then(
                if (onRetry != null) Modifier.clickable(role = Role.Button, onClickLabel = L.common.retry, onClick = onRetry)
                else Modifier
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.BrokenImage, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(6.dp))
        Text(
            L.components.agentToolCallCard.pictureNotAvailable(name),
            fontSize = 10.5.sp,
            color = Color.Gray,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (onRetry != null) {
            Spacer(Modifier.size(6.dp))
            Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(16.dp))
        }
    }
}

/** The last tile when there are more pictures: the next one dimmed under "+N"; the tile alone takes the tap. */
@Composable
private fun MoreTile(image: ChatAttachment, more: Int, onOpen: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = L.components.agentToolCallCard.morePictures(more)) { onOpen() },
        contentAlignment = Alignment.Center
    ) {
        UserMessageImageItem(attachment = image, modifier = Modifier.fillMaxSize(), sizePx = THUMB_PX, onImageClick = null)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
            Text("+$more", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

/** All of a tool's pictures full screen: swipe between them; "3 / 12" and the name on top; zoom opens one alone. */
@Composable
private fun ToolPicturesViewer(images: List<ChatAttachment>, names: List<String>, start: Int, onDismiss: () -> Unit) {
    val pager = rememberPagerState(initialPage = start) { images.size }
    var zoom by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pager, beyondViewportPageCount = 1, key = { images[it].id }, modifier = Modifier.fillMaxSize()) { page ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    UserMessageImageItem(
                        attachment = images[page],
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.Fit,
                        imageModifier = Modifier.fillMaxWidth(),
                        onImageClick = { zoom = it }
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, L.components.agentToolCallCard.closePictures, tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text("${pager.currentPage + 1} / ${images.size}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(names[pager.currentPage], fontSize = 11.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { zoom = attachmentRawUri(images[pager.currentPage]) }) {
                    Icon(Icons.Default.ZoomIn, L.components.agentToolCallCard.zoomPicture, tint = Color.White)
                }
            }
        }
    }
    zoom?.let { url -> FullScreenImageDialog(imageUrl = url, title = names[pager.currentPage], onDismiss = { zoom = null }) }
}
