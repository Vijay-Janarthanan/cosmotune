package com.cosmotune.ui.settings

import androidx.compose.runtime.Composable
import com.cosmotune.music.data.model.Song
import com.cosmotune.ui.sheets.CosmoAlertDialog

@Composable
fun SongRecognitionDialog(
    onClose: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    ensureMicrophone: ((Boolean) -> Unit) -> Unit,
    listenOnOpen: Boolean = false,
) = CosmoAlertDialog(
    onDismissRequest = onClose,
    title = "Recognize music",
    confirmLabel = "Close",
    onConfirm = onClose,
    content = {
        SongRecognitionRows(onPlay = onPlay, ensureMicrophone = ensureMicrophone, showRecents = true, listenOnOpen = listenOnOpen)
    },
)
