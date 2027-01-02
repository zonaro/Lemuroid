package com.swordfish.lemuroid.app.shared.game

import android.view.MotionEvent
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.swordfish.lemuroid.common.view.disableTouchEvents
import com.swordfish.libretrodroid.session.LibretroDroidSession
import com.swordfish.libretrodroid.session.SessionState

@Composable
fun GameSurface(
    modifier: Modifier = Modifier,
    sessionState: SessionState,
    hasTouchScreen: Boolean,
    video: com.swordfish.lemuroid.app.shared.settings.GameVideoSettings?,
) {
    if (sessionState != SessionState.Ready) {
        Box(modifier = modifier)
        return
    }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            SurfaceView(viewContext).apply {
                if (video?.performanceMode == true) {
                    addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                        val scaled = video.fixedSurfaceSize(right - left, bottom - top)
                        if (scaled == null) {
                            holder.setSizeFromLayout()
                        } else {
                            holder.setFixedSize(scaled.first, scaled.second)
                        }
                    }
                }
                keepScreenOn = true
                isFocusable = false
                isFocusableInTouchMode = false
                if (hasTouchScreen) {
                    // TODO This needs to be migrated to a PadKit touchpad for simplicity.
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                                LibretroDroidSession.sendTouchEvent(
                                    (2f * event.x / view.width - 1f).coerceIn(-1f, 1f),
                                    (2f * event.y / view.height - 1f).coerceIn(-1f, 1f),
                                )
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                                LibretroDroidSession.sendTouchEvent(
                                    -10f,
                                    10f,
                                )
                        }
                        true
                    }
                } else {
                    disableTouchEvents()
                }
                LibretroDroidSession.attach(this)
            }
        },
        onRelease = { LibretroDroidSession.detach() },
    )
}
