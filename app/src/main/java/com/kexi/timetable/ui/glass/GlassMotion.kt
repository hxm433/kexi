package com.kexi.timetable.ui.glass

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Flowmix 的动效参数，集中一处。
 *
 * 规范原文（第八节）：
 *  - 玻璃参数过渡 1500ms 默认曲线
 *  - Sheet 上滑 420ms `cubic-bezier(.2,.9,.2,1)`
 *  - 卡片入场 400–420ms `cubic-bezier(.2,.8,.2,1)`，stagger 45ms
 *  - 按压反馈 200ms
 *  - 颜色/背景过渡 220ms
 *
 * 之前全项目只有拖动吸附一处动画，其余都是瞬变 —— 这就是"动画不完全"的来源。
 */
object GlassMotion {

    /**
     * 动效总开关（设置里的「动效」）。
     *
     * 规范 11.3：动效 / 涟漪 / 音效都必须能单独关闭（无障碍要求）。
     * 这里把时长做成 getter —— 关掉时全部返回 0，所有 `tween(GlassMotion.X_MS)`
     * 自动退化成瞬变，**调用点一行都不用改**。
     */
    @Volatile
    var animationsEnabled: Boolean = true

    /** 震动总开关（设置里的「震动反馈」）。 */
    @Volatile
    var hapticsEnabled: Boolean = true

    val PRESS_MS: Int get() = if (animationsEnabled) 200 else 0
    val COLOR_MS: Int get() = if (animationsEnabled) 220 else 0
    val BASE_MS: Int get() = if (animationsEnabled) 300 else 0
    val SHEET_MS: Int get() = if (animationsEnabled) 420 else 0
    val ENTRANCE_MS: Int get() = if (animationsEnabled) 420 else 0
    val GLASS_MS: Int get() = if (animationsEnabled) 1500 else 0

    /** 列表项递进：每项晚 45ms。 */
    val STAGGER_MS: Int get() = if (animationsEnabled) 45 else 0

    /** 入场位移：只动 14dp，不做大位移。 */
    const val ENTRANCE_OFFSET_DP = 14f

    /** `cubic-bezier(.2,.9,.2,1)` —— Sheet 上滑 */
    val Emphasized: Easing = CubicBezierEasing(0.2f, 0.9f, 0.2f, 1f)

    /** `cubic-bezier(.2,.8,.2,1)` —— 卡片入场 / 按压 */
    val Standard: Easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    /**
     * 弹簧规格：玻璃界面的动效要有「质量」——被手指打断时能顺势接住，
     * 而不是线性播完再跳。damping 0.82 略带回弹但不夸张。
     */
    fun <T> spring(damping: Float = 0.82f, stiffness: Float = 420f) =
        spring<T>(
            dampingRatio = damping,
            stiffness = stiffness
        )

    /** 内容切换（tab / 周）：比 sheet 更紧，避免页面晃。 */
    fun <T> springSnappy() = spring<T>(damping = 0.86f, stiffness = 620f)

    /** token 化的 spring 工厂：可调参数集中在 [GlassMotionSpec]，调用点不再写裸数字。 */
    fun <T> fast(): FiniteAnimationSpec<T> =
        spring<T>(dampingRatio = GlassMotionSpec.FAST_DAMPING, stiffness = GlassMotionSpec.FAST_STIFFNESS)

    fun <T> base(): FiniteAnimationSpec<T> =
        spring<T>(dampingRatio = GlassMotionSpec.BASE_DAMPING, stiffness = GlassMotionSpec.BASE_STIFFNESS)

    fun <T> sheet(): FiniteAnimationSpec<T> =
        spring<T>(dampingRatio = GlassMotionSpec.SHEET_DAMPING, stiffness = GlassMotionSpec.SHEET_STIFFNESS)

    fun <T> expand(): FiniteAnimationSpec<T> =
        spring<T>(dampingRatio = GlassMotionSpec.EXPAND_DAMPING, stiffness = GlassMotionSpec.EXPAND_STIFFNESS)

    /** 动效开关关闭时全部即时（与 [animationsEnabled] 语义一致）。 */
    fun <T> of(animeEnabled: Boolean, spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        if (animeEnabled) spec else snap()

    /** 第 [index] 项的入场延迟。 */
    fun staggerDelay(index: Int, capMs: Int = 8 * 45): Int =
        (index * STAGGER_MS).coerceAtMost(if (animationsEnabled) capMs else 0)
}

/**
 * 带按压反馈的点击：`scale(0.975)` + 200ms。
 *
 * 规范把「视觉：按下缩放 + 涟漪」列为反馈第一层。我们不用涟漪（玻璃上水波纹很脏），
 * 但缩放必须留 —— 之前只在 `pressScale` 里定义过，从来没被调用。
 *
 * 只留一个参数：尾随 lambda 永远绑到最后一个参数，多一个带默认值的 `enabled`
 * 会让 `.pressable { }` 绑到 Boolean 上，而 `.pressable(fn)` 又要求它在前 —— 两边都不成立。
 */
@Composable
fun Modifier.pressable(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = tween(GlassMotion.PRESS_MS, easing = GlassMotion.Standard),
        label = "press"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            onClick = onClick
        )
}

/**
 * 列表项入场：淡入 + 上移 14dp，按 [index] 每项晚 45ms。
 *
 * 规范 8.1：卡片入场 400–420ms，`cubic-bezier(.2,.8,.2,1)`，stagger 45ms。
 * 「stagger 明显」是明确的动效原则之一 —— 列表一次性铺开没有节奏感。
 */
@Composable
fun EntranceItem(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var shown by remember { mutableStateOf(false) }
    val offsetPx = with(LocalDensity.current) { GlassMotion.ENTRANCE_OFFSET_DP.dp.toPx() }.toInt()
    LaunchedEffect(Unit) {
        delay(GlassMotion.staggerDelay(index).toLong())
        shown = true
    }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(GlassMotion.ENTRANCE_MS, easing = GlassMotion.Standard)) +
            slideInVertically(tween(GlassMotion.ENTRANCE_MS, easing = GlassMotion.Standard)) { offsetPx },
        modifier = modifier
    ) {
        content()
    }
}

/**
 * 触觉反馈：规范「反馈层次」第二层。
 *
 * 统一走 [GlassMotion.hapticsEnabled]，设置里关掉就一点不震；
 * 所有调用都包 `runCatching`，个别 ROM 没有马达也不会崩。
 */
class Haptics(private val haptic: HapticFeedback) {

    /** 轻点：切换开关、点分段、点导航项。 */
    fun tick() {
        if (!GlassMotion.hapticsEnabled) return
        runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }

    /** 重一点：长按进入拖动、删除这类不可逆操作。 */
    fun confirm() {
        if (!GlassMotion.hapticsEnabled) return
        runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val h = LocalHapticFeedback.current
    return remember(h) { Haptics(h) }
}

/**
 * 数值 / 文字切换时纵向滚动一下（步进器、状态胶囊、倒计时）。
 *
 * 规范 8.3「状态切换 = 音效 + 胶囊圆点变色」—— 我们没有音效，所以把
 * 文字切换做成 220ms 的滚动淡入，避免数字直接跳变。
 */
@Composable
fun AnimatedValueText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            val up = targetState.length >= initialState.length
            val enter = slideInVertically(tween(GlassMotion.COLOR_MS, easing = GlassMotion.Standard)) {
                if (up) it / 2 else -it / 2
            } + fadeIn(tween(GlassMotion.COLOR_MS))
            val exit = slideOutVertically(tween(GlassMotion.COLOR_MS, easing = GlassMotion.Standard)) {
                if (up) -it / 2 else it / 2
            } + fadeOut(tween(GlassMotion.COLOR_MS))
            (enter togetherWith exit).using(SizeTransform(clip = false))
        },
        label = "value"
    ) { t ->
        Text(text = t, modifier = modifier, style = style, color = color, textAlign = textAlign)
    }
}

/**
 * 二级页 / 分组的转场：淡入 + 24dp 横向位移。
 *
 * 规范 8.2「位移小」——这里只用 1/14 屏宽（约 28dp），不做整屏推拉。
 * 前进从右侧来，返回从左侧来，方向感一致。
 *
 * **必须是函数，不能是顶层 `val`**：`GlassMotion.BASE_MS` 是 getter，关掉动效时
 * 返回 0；而顶层 val 在类加载那一刻就求值一次，之后用户再关「动效」，
 * 这四个转场仍然按 300ms/220ms 播 —— 开关对设置页分组切换失效。
 * 改成每次调用现算，才能跟着开关走。
 */
fun pageEnterForward() = fadeIn(GlassMotion.base()) +
    slideInHorizontally(GlassMotion.base()) { it / 14 }

fun pageExitForward() = fadeOut(GlassMotion.base()) +
    slideOutHorizontally(GlassMotion.base()) { -it / 20 }

fun pageEnterBack() = fadeIn(GlassMotion.base()) +
    slideInHorizontally(GlassMotion.base()) { -it / 14 }

fun pageExitBack() = fadeOut(GlassMotion.base()) +
    slideOutHorizontally(GlassMotion.base()) { it / 20 }
