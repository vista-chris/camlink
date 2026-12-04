package studio.camlink.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import studio.camlink.AppContainer
import studio.camlink.data.GalleryPhoto
import studio.camlink.ui.components.EmptyState
import studio.camlink.ui.components.IconCircleButton
import studio.camlink.ui.components.ScreenHeader
import studio.camlink.ui.components.StudioCard
import studio.camlink.ui.components.Thumbnail
import studio.camlink.ui.components.rememberPhotoBitmap
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.Ink
import studio.camlink.ui.theme.Panel
import studio.camlink.ui.theme.PanelElevated
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary
import studio.camlink.ui.viewmodel.GalleryViewModel
import studio.camlink.util.Formatters
import studio.camlink.util.rememberPermissionController

@Composable
fun GalleryScreen(container: AppContainer) {
    val viewModel: GalleryViewModel = viewModel()
    val photos by viewModel.photos.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val permissions = rememberPermissionController()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<GalleryPhoto?>(null) }

    LaunchedEffect(permissions.galleryGranted) {
        if (permissions.galleryGranted) viewModel.refresh()
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenHeader(
                title = "Gallery",
                subtitle = if (photos.isEmpty()) "Stills captured during a broadcast" else "${photos.size} recent stills",
                trailing = {
                    IconCircleButton(
                        icon = Icons.Filled.Refresh,
                        contentDescription = "Refresh gallery",
                        onClick = viewModel::refresh,
                        background = PanelElevated,
                        tint = TextSecondary,
                    )
                },
            )

            if (!permissions.galleryGranted) {
                Box(Modifier.padding(20.dp)) {
                    StudioCard {
                        Text(
                            "Photo access is needed to list stills",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Android 13+ requires READ_MEDIA_IMAGES; older versions require " +
                                "READ_EXTERNAL_STORAGE. Photos are stored in Pictures/CamLink.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = permissions::requestGallery) {
                            Text("Grant photo access", color = Accent)
                        }
                    }
                }
            } else if (loading && photos.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent, strokeWidth = 2.dp)
                }
            } else if (photos.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.PhotoLibrary,
                    title = "No photos yet",
                    body = "Stills captured during a broadcast are saved to Pictures/CamLink " +
                        "and appear here.",
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(132.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(photos, key = { it.id }) { photo ->
                        PhotoTile(photo = photo, onClick = { selected = photo })
                    }
                }
            }
            if (error != null) {
                Text(
                    text = error ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = studio.camlink.ui.theme.LiveRed,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        )
    }

    selected?.let { photo ->
        PhotoDialog(
            photo = photo,
            onDismiss = { selected = null },
            onDelete = {
                viewModel.delete(photo)
                selected = null
                scope.launch { snackbar.showSnackbar("Photo deleted") }
            },
        )
    }
}

@Composable
private fun PhotoTile(photo: GalleryPhoto, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Thumbnail(
            uriString = photo.uri.toString(),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = Formatters.dateTime(photo.dateAddedSeconds),
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
        Text(
            text = Formatters.bytes(photo.sizeBytes),
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary,
        )
    }
}

@Composable
private fun PhotoDialog(
    photo: GalleryPhoto,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val bitmap = rememberPhotoBitmap(photo.uri.toString(), maxSize = 1_600)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Panel,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            photo.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                        )
                        Text(
                            Formatters.dateTime(photo.dateAddedSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextTertiary,
                        )
                    }
                    TextButton(onClick = onDelete) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete photo",
                            tint = studio.camlink.ui.theme.LiveRed,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Close",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = photo.displayName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 560.dp)
                            .background(Color.Black),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Accent, strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}
