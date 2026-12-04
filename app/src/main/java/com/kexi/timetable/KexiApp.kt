package com.kexi.timetable

import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.DefaultLifecycleObserver

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.core.log.Diag
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.di.AppContainer
import com.kexi.timetable.reminder.KeepAliveSync

/** 日志 TAG。与 `ReminderScheduler.kt` 的写法保持一致：顶层私有常量，不额外生成 Companion 类。 */
private const val TAG = "KexiApp"

/**
 * 「同格重叠清洗」的当前版本号。
 *
 * 以后若清洗规则再变（比如新增一条判定），把这个数 +1，已升级的用户会在
 * 下次启动时重新清一遍；平时它不变，清洗就只在首次安装时跑一次。
 */
private const val OVERLAP_DEDUPE_VERSION = 1

class KexiApp : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // 必须先 init，后面所有落盘动作都依赖它持有一个 Application 引用
        Diag.init(this)
        // 必须**同步**读出档位再开跑。
        //
        // 之前这里写死 STANDARD，等 UI 首帧再切档 —— 实测结果是：用户选了「精简」，
        // 冷启动最先记下的 5 条 INFO 仍然进了缓冲（那几百毫秒里 UI 还没跑起来）。
        // 只读一个 Int，代价是一次文件读，比「档位形同虚设」划算得多。
        Diag.setVerbosity(
            DiagLog.Verbosity.of(container.settingsStore.diagVerbosityBlocking())
        )
        installCrashRecorder()
        // 把上次崩溃的现场读回内存：崩溃发生在旧进程，新进程的 crash 变量是空的，
        // 不读回来的话设置页永远不会提示「上次闪退过」，用户也就不会去导出。
        Diag.restorePendingCrash()
        // 恢复上一进程留下的事件链（切后台时存过一份）。
        // 这样「遇到问题 → 锁屏 → 几小时后回来导出」不会只剩后半段。
        Diag.restoreSession()
        // 进程级前后台监听（原来是自己数 Activity 数量，多窗口/画中画下会算错）。
        // 进入后台 → 存一份会话快照：频率极低、覆盖同一个文件，不违背「不随时写盘」。
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                    runCatching { Diag.saveSession() }
                }
            }
        )
        // 只播种；WorkManager 的初始化和排程放到首帧之后（见 MainActivity），
        // 否则冷启动要等它打开 workdb，容易触发 "failed to complete startup"。
        appScope.launch {
            // `launch` 里未捕获的异常会交给默认 uncaughtExceptionHandler，在 Android 上
            // 等于整个进程崩溃。而这里是**每次冷启动**都跑的播种路径：首次启动时数据库
            // 刚建好、磁盘可能已满、DB 文件可能损坏 —— 一旦抛出，用户每次打开都闪退。
            // 播种失败不影响使用：界面会走「无学期」空态，用户可手动新建。
            // 但不能静默：留一条日志，否则数据库损坏这类问题永远查不到。
            catchingCancellable { container.repo.ensureSeeded() }
                .onFailure {
                    Log.e(TAG, "播种默认学期失败，将以空态启动", it)
                    DiagLog.error(TAG, "播种默认学期失败，将以空态启动", it)
                }

            // 同格只允许一门课：把旧版本遗留的重叠时段清掉。
            //
            // 只在「首次安装 / 升级到新清洗版本」时跑一次：清洗幂等，但它是
            // 全表遍历（学期×课表×课程×时段），每次冷启动都跑纯属浪费；
            // 新增的重叠数据本来就写不进来（仓储层 enforceNoOverlap 硬拦）。
            // 只有成功才回写版本号 —— 失败（磁盘满 / DB 忙）下次启动会重试。
            if (container.settingsStore.overlapDedupeVersionBlocking() < OVERLAP_DEDUPE_VERSION) {
                catchingCancellable { container.repo.dedupeOverlappingSlots() }
                    .onSuccess { removed ->
                        if (removed > 0) DiagLog.info(TAG, "启动清洗：同格重叠时段 $removed 条")
                        container.settingsStore.setOverlapDedupeVersion(OVERLAP_DEDUPE_VERSION)
                    }
                    .onFailure { DiagLog.warn(TAG, "清洗重叠时段失败（下次启动会重试）", it) }
            }

            // 修正历史节次方案：清掉午休（BREAK）与「08:00 一路连排」两种旧形态。
            //
            // 必须放在 ensureSeeded 之后：新装用户此时方案已是三段起排，
            // 修复逻辑的判据（无 BREAK 且非 uniform）不会命中，等于空跑。
            // 老用户则在这里一次性修好，避免「升级后课表中间还挂着一行午休」。
            catchingCancellable { container.repo.repairLegacySchemes() }
                .onFailure {
                    Log.w(TAG, "节次方案迁移失败（不影响启动）", it)
                }

            // 常驻服务与设置对齐。
            //
            // 为什么要在每次冷启动都做：服务可能因系统内存压力被杀（START_STICKY 不保证
            // 一定重建），而用户设置仍是「开」。这里对一次状态，开着的补起来、关掉的停掉。
            // 只在通知权限也具备时才真正启动，否则 startForeground 必失败。
            catchingCancellable {
                val enabled = container.repo.settings.first().keepAliveEnabled
                KeepAliveSync.apply(this@KexiApp, enabled)
            }.onFailure {
                Log.w(TAG, "常驻服务同步失败（不影响提醒）", it)
            }
        }
    }

    /**
     * 装崩溃记录器。
     *
     * ## 为什么必须装
     *
     * 「闪退后能查到原因」只有这一条路径：进程被系统杀掉时，内存里的环形缓冲
     * 会一起消失，唯一能在死前落盘的机会就是这个 handler。
     *
     * ## 三件必须做对的事
     *
     * 1. **先落盘再交给原 handler** —— 顺序反了的话原 handler 起完 Intent 进程就没了，
     *    文件写不完整。
     * 2. **自己不能抛异常** —— handler 里抛异常等于把「可诊断的崩溃」变成
     *    「连崩溃信息都没有的崩溃」，用 `runCatching` 全包住。
     * 3. **必须调原 handler** —— 否则系统的崩溃上报、重启行为都会被破坏，
     *    Android 会认为应用「静默死亡」，某些 ROM 还会弹「应用无响应」。
     */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // 顺序不能换：先落盘，再把控制权交回系统。
            // 原 handler 返回后进程通常立刻终止，文件还没写完就什么都不剩了。
            runCatching { Diag.recordCrash(throwable) }
            // 原 handler 自己也要包一层：它若抛出，会把「原始崩溃」变成
            // 「handler 的异常」，反而丢掉真正的根因。但**必须调用**它，
            // 否则系统收不到崩溃上报，部分 ROM 会当成静默死亡。
            runCatching { previous?.uncaughtException(thread, throwable) }
        }
    }

}
