package com.codetrio.spatialflow.ui.library

import android.app.Activity
import android.app.RecoverableSecurityException
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.codetrio.spatialflow.ui.SnackbarController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Android 10 grants one writable URI per prompt. Newer MediaStore versions can delete a batch. */
@Composable
internal fun rememberMediaDeletion(onFinished: () -> Unit): (List<Uri>) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val context = LocalContext.current
    var pending by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var prompted by rememberSaveable { mutableIntStateOf(0) }
    var grantedUri by rememberSaveable { mutableStateOf<String?>(null) }
    val finished by rememberUpdatedState(onFinished)
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            if (Build.VERSION.SDK_INT >= 30) pending = ArrayList(pending.drop(prompted))
            else grantedUri = pending.firstOrNull()
        } else pending = arrayListOf()
        prompted = 0
        if (pending.isEmpty()) finished()
    }
    LaunchedEffect(pending, prompted, grantedUri) {
        if (pending.isEmpty() || prompted > 0) return@LaunchedEffect
        val work = pending.toList()
        try {
            for ((index, value) in work.withIndex()) {
                val uri = Uri.parse(value)
                try {
                    val deleted = withContext(Dispatchers.IO) {
                        when {
                            uri.scheme == "file" -> uri.path?.let { File(it).delete() } == true
                            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(resolver, uri)
                            else -> resolver.delete(uri, null, null) > 0
                        }
                    }
                    if (!deleted) throw IOException("Unable to delete track")
                } catch (denied: SecurityException) {
                    if (value == grantedUri) throw denied
                    val rest = work.drop(index)
                    val intent = when {
                        Build.VERSION.SDK_INT >= 30 && uri.authority == MediaStore.AUTHORITY -> {
                            val group = rest.take(200).map(Uri::parse).takeWhile { it.authority == MediaStore.AUTHORITY }
                            MediaStore.createDeleteRequest(resolver, group).also { prompted = group.size }
                        }
                        Build.VERSION.SDK_INT == 29 && denied is RecoverableSecurityException ->
                            denied.userAction.actionIntent.also { prompted = 1 }
                        else -> throw denied
                    }
                    pending = ArrayList(rest)
                    consent.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                    return@LaunchedEffect
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { SnackbarController.showMessage("Couldn't delete all selected tracks") }
        pending = arrayListOf()
        prompted = 0
        grantedUri = null
        finished()
    }
    return { uris ->
        if (pending.isEmpty()) { grantedUri = null; pending = ArrayList(uris.distinct().map(Uri::toString)) }
    }
}
