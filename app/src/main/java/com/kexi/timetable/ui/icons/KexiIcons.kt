package com.kexi.timetable.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * 全app自有的图标集。
 *
 * 之前依赖 `material-icons-extended`：那个包里有 11,400 个图标类，而课隙实际只用 7 个 ——
 * 它一个包就占了 dex 的近一半（release 包 12.32 MiB）。R8 虽然会删未引用的类，
 * 但 `materialIcon(name) { ... }` 是 inline 函数 + 大量 float 常量，压缩后仍然很重，
 * 而且每次加图标都要把整个 12MB 依赖拖进来。
 *
 * 做法和 ComposeGears/Valkyrie 一致：把在用的图标抠成自己的 `ImageVector`，
 * 然后从依赖里删掉 `material-icons-extended`。新增图标只需在这里加一行 path data。
 *
 * path data 是 Material Icons 的 24dp 标准网格，直接用 [PathParser] 解析，
 * 不用手写 `moveTo/lineTo` 调用。
 */
object KexiIcons {

    /** 加号 */
    val Add: ImageVector by lazy {
        build("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
    }

    /** 展开箭头（设置卡片折叠） */
    val ExpandMore: ImageVector by lazy {
        build("ExpandMore", "M16.59,8.59L12,13.17 7.41,8.59 6,10l6,6 6,-6z")
    }

    /** 返回（RTL 自动镜像） */
    val ArrowBack: ImageVector by lazy {
        build("ArrowBack", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    }

    /** 右箭头（设置项进入下一级，RTL 自动镜像） */
    val KeyboardArrowRight: ImageVector by lazy {
        build("KeyboardArrowRight", "M8.59,16.59L13.17,12 8.59,7.41 10,6l6,6 -6,6z")
    }

    /** 今天 */
    val Today: ImageVector by lazy {
        build(
            "Today",
            "M19,3h-1V1h-2v2H8V1H6v2H5C3.89,3 3.01,3.9 3.01,5L3,19c0,1.1 0.89,2 2,2h14" +
                "c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM19,19H5V8h14v11zM7,10h5v5H7z"
        )
    }

    /** 月历（周视图） */
    val CalendarMonth: ImageVector by lazy {
        build(
            "CalendarMonth",
            "M19,4h-1V2h-2v2H8V2H6v2H5C3.89,4 3.01,4.9 3.01,6L3,20c0,1.1 0.89,2 2,2h14" +
                "c1.1,0 2,-0.9 2,-2V6C21,4.9 20.1,4 19,4zM19,20H5V10h14V20z" +
                "M9,14H7v-2h2V14zM13,14h-2v-2h2V14zM17,14h-2v-2h2V14z" +
                "M9,18H7v-2h2V18zM13,18h-2v-2h2V18zM17,18h-2v-2h2V18z"
        )
    }

    /** 设置（齿轮） */
    val Settings: ImageVector by lazy {
        build(
            "Settings",
            "M19.43,12.98c0.04,-0.32 0.07,-0.64 0.07,-0.98s-0.02,-0.66 -0.07,-0.98l2.11,-1.65" +
                "c0.19,-0.15 0.24,-0.42 0.12,-0.64l-2,-3.46c-0.09,-0.16 -0.26,-0.25 -0.44,-0.25" +
                "-0.06,0 -0.12,0.01 -0.17,0.03l-2.49,1c-0.52,-0.4 -1.08,-0.73 -1.69,-0.98l-0.38,-2.65" +
                "C14.46,2.18 14.25,2 14,2h-4c-0.25,0 -0.46,0.18 -0.49,0.42l-0.38,2.65" +
                "c-0.61,0.25 -1.17,0.59 -1.69,0.98l-2.49,-1c-0.06,-0.02 -0.12,-0.03 -0.18,-0.03" +
                "-0.17,0 -0.34,0.09 -0.43,0.25l-2,3.46c-0.13,0.22 -0.07,0.49 0.12,0.64l2.11,1.65" +
                "c-0.04,0.32 -0.07,0.65 -0.07,0.98s0.02,0.66 0.07,0.98l-2.11,1.65" +
                "c-0.19,0.15 -0.24,0.42 -0.12,0.64l2,3.46c0.09,0.16 0.26,0.25 0.44,0.25" +
                "c0.06,0 0.12,-0.01 0.17,-0.03l2.49,-1c0.52,0.4 1.08,0.73 1.69,0.98l0.38,2.65" +
                "c0.03,0.24 0.24,0.42 0.49,0.42h4c0.25,0 0.46,-0.18 0.49,-0.42l0.38,-2.65" +
                "c0.61,-0.25 1.17,-0.59 1.69,-0.98l2.49,1c0.06,0.02 0.12,0.03 0.18,0.03" +
                "c0.17,0 0.34,-0.09 0.43,-0.25l2,-3.46c0.12,-0.22 0.07,-0.49 -0.12,-0.64l-2.11,-1.65z" +
                "M12,15.5c-1.93,0 -3.5,-1.57 -3.5,-3.5s1.57,-3.5 3.5,-3.5 3.5,1.57 3.5,3.5" +
                " -1.57,3.5 -3.5,3.5z"
        )
    }

    private fun build(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            addPath(
                pathData = PathParser().parsePathString(pathData).toNodes(),
                fill = SolidColor(Color.Black)
            )
        }.build()
}
