package com.lantai.reader.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lantai.reader.common.Tm
import com.lantai.reader.common.t
import com.lantai.reader.reader.ReaderHost
import com.lantai.reader.model.PrefKeys
import com.lantai.reader.model.Prefs
import com.lantai.reader.model.Store
import com.lantai.reader.net.TtsService
import com.lantai.reader.net.readingTracker
import kotlinx.coroutines.launch

private const val FLUSH_JS =
    "(function(){var e=window.EbookReader;if(e&&e.flush){e.flush();}})()"

private const val BACK_JS =
    "(function(){var e=window.EbookReader;if(e&&e.back){e.back();}})()"

@Composable
fun ReaderScreen() {
    val C = Tm.pal
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val ctl = if (window != null) WindowCompat.getInsetsController(window, view) else null
        val prev = ctl?.systemBarsBehavior ?: WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        val keep = Prefs.bool(PrefKeys.keepScreen, true)
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        if (keep) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            ctl?.show(WindowInsetsCompat.Type.systemBars())
            ctl?.systemBarsBehavior = prev
            if (keep) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(Unit) {
        try {
            ReaderHost.visible = true
            val id = Store.readerBookId
            if (id.isEmpty()) {
                Nav.pop()
                return@LaunchedEffect
            }
            if (!id.startsWith("local:")) {
                readingTracker.start(id, 0, Store.readerIncognito)
            }
            if (TtsService.count() > 0 && ReaderHost.loadedBookId.isNotEmpty() && ReaderHost.loadedBookId != id) {
                TtsService.stop()
            }
            Store.backHook = {
                if (!ReaderHost.busy) {
                    ReaderHost.exec(FLUSH_JS)
                    ReaderHost.visible = false
                    false
                } else {
                    ReaderHost.exec(BACK_JS)
                    true
                }
            }
            Store.readerExitHook = {
                ReaderHost.exec(FLUSH_JS)
                ReaderHost.visible = false
                Nav.pop()
            }
            ReaderHost.open(id)
        } catch (e: Throwable) {
            ReaderHost.visible = false
            Nav.pop()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            Store.backHook = null
            Store.readerExitHook = null
            ReaderHost.visible = false
            Store.readerIncognito = false
            if (!TtsService.playing()) {
                scope.launch { readingTracker.stop() }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(C.bg))
}
