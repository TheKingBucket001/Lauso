package bk.launcher.lauso

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

/** Stable positions in the existing nested-scroll chain, independent of recording sessions. */
internal enum class ScrollTraceLayer(val stableId: String, val page: String, val position: String) {
    HOME_LIST_OUTER("home.list.overscroll.outer", "home", "outside list overscroll"),
    HOME_LIST_INNER("home.list.overscroll.inner", "home", "inside list overscroll"),
    HOME_PTR_PARENT("home.ptr.parent", "home", "parent side of pull-to-refresh"),
    SETTINGS_LIST_OUTER("settings.list.overscroll.outer", "settings", "outside list overscroll"),
    SETTINGS_LIST_INNER("settings.list.overscroll.inner", "settings", "inside list overscroll"),
    SETTINGS_PTR_PARENT("settings.ptr.parent", "settings", "parent side of pull-to-refresh"),
    PAGER_OUTER("pager.outer", "pager", "outside horizontal pager"),
}

internal object ScrollTracePhase {
    const val PRE_SCROLL = 0
    const val POST_SCROLL = 1
    const val PRE_FLING = 2
    const val POST_FLING = 3
}

/** Observes callback arguments only. It never calls another connection or consumes anything. */
@Composable
internal fun Modifier.traceNestedScroll(layer: ScrollTraceLayer): Modifier {
    // Do not key this on active/enabled: starting a capture must not replace parent connections.
    val connection = remember(layer) { createScrollTraceConnection(layer) }
    return nestedScroll(connection)
}

internal fun createScrollTraceConnection(layer: ScrollTraceLayer): NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                ScrollDiagnostics.onNestedBoundary(layer.ordinal, ScrollTracePhase.PRE_SCROLL,
                    sourceCode(source), available.x, available.y, 0f, 0f)
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                ScrollDiagnostics.onNestedBoundary(layer.ordinal, ScrollTracePhase.POST_SCROLL,
                    sourceCode(source), available.x, available.y, consumed.x, consumed.y)
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                ScrollDiagnostics.onNestedBoundary(layer.ordinal, ScrollTracePhase.PRE_FLING,
                    0, available.x, available.y, 0f, 0f)
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                ScrollDiagnostics.onNestedBoundary(layer.ordinal, ScrollTracePhase.POST_FLING,
                    0, available.x, available.y, consumed.x, consumed.y)
                return Velocity.Zero
            }
        }

private fun sourceCode(source: NestedScrollSource): Int = when (source) {
    NestedScrollSource.UserInput -> 1
    NestedScrollSource.SideEffect -> 2
    else -> 0
}
