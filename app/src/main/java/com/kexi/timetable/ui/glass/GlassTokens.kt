package com.kexi.timetable.ui.glass

import androidx.compose.ui.unit.dp

/** 层级（Compose 用 Modifier.zIndex，数值越大越靠上）。 */
object GlassZ {
    const val BACKGROUND = 0f
    const val CONTENT = 10f
    const val CARD = 20f
    const val NAV = 30f
    const val OVERLAY = 40f
    const val FEEDBACK = 50f
    const val SPLASH = 60f
}

/** 材质尺寸/透明度/光影。 */
object GlassSize {
    val CORNER_S = 16.dp
    val CORNER_M = 24.dp
    val CORNER_L = 32.dp
    const val BLUR_DEFAULT = 25f
    const val BLUR_NAV = 14f
    const val BORDER_ALPHA = 0.14f
    const val RIM_ALPHA = 0.55f

}

/** 组件状态。 */
object GlassState {
    const val PRESS_SCALE = 0.985f
    val PRESS_CORNER_BUMP = 2.dp
    const val PRESS_HIGHLIGHT_BUMP = 0.2f
    const val DISABLED_ALPHA = 0.38f
    const val DRAG_SCALE = 1.02f

}

/** 响应式断点。 */
object GlassBreakpoint {
    val PHONE_MAX = 600.dp
    val TABLET_MIN = 840.dp
    val NAV_MAX_WIDTH = 480.dp
}

/** 动效数值（spring 的构造在 GlassMotion 里做，这里只存可调参数）。 */
object GlassMotionSpec {
    const val FAST_DAMPING = 0.80f
    const val FAST_STIFFNESS = 900f
    const val BASE_DAMPING = 0.85f
    const val BASE_STIFFNESS = 600f
    const val SHEET_DAMPING = 0.90f
    const val SHEET_STIFFNESS = 420f
    const val EXPAND_DAMPING = 0.82f
    const val EXPAND_STIFFNESS = 380f
    const val FADE_MS = 180
}