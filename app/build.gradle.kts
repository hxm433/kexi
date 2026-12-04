plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.kexi.timetable"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kexi.timetable"
        minSdk = 26
        targetSdk = 34
        versionCode = 34
        versionName = "0.1"

        // ABI 只打 32/64 位 ARM —— 手机端没有任何设备需要 x86。
        //
        // 实测（release + R8）：ONNX Runtime 完整版每个 ABI 12~20MB，
        // 四个全打是 71MB；只打 arm64 + v7a 是 29MB。x86 只在模拟器上需要，
        // 由 debug buildType 单独加回来（见 buildTypes.debug.ndk）。
        // ABI 默认 x86_64（本机 MuMu 验收用）；真机包用 `-Pkexi.abi=arm64-v8a` 覆盖构建，
        // 避免为了出一个真机包去改文件、再改回来（配置漂移风险）。
        ndk {
            abiFilters += listOf((project.findProperty("kexi.abi") as String?) ?: "x86_64")
        }
    }

    buildTypes {
        release {
            // R8：12k 行代码 + 一堆反射（Room / ML Kit / Glance），不混淆等于把源码发出去
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 还没配正式签名：先用 debug 签名，保证 release 包能装能测。
            // 发布前把这一行换成自己的 signingConfig。
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
            // 调试包补上 x86_64：本机模拟器是 x86_64，没有它装不上。
            // release 不带 x86，否则白白多 40MB（用户设备用不到）。
            ndk {
                abiFilters.clear()
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }

    buildFeatures {
        compose = true
    }

    // 源码来源：-PnoComments 时切换到由 qc/strip_comments.py 生成的无注释副本。
    // 两份源码唯一区别是注释，编译出的字节码必须一致（由 qc 脚本验证）。
    sourceSets {
        named("main") {
            if (project.hasProperty("noComments")) {
                java.setSrcDirs(listOf("src/main/java-nocomments"))
            }
        }
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
            // PdfBox 依赖的 BouncyCastle 把 PQC 算法测试向量打进 jar，占了 3.96 MiB，
            // 课隙只用它读 PDF 文字层，根本走不到后量子签名。这是官方文档推荐的做法。
            "org/bouncycastle/pqc/**",
            "/META-INF/versions/**"
        )
        // ONNX 模型已经在磁盘上是压缩过的 protobuf，aapt 再 deflate 一遍
        // 只能省 1~2%，却要在每次装载时解压到内存（模型 6MB，解压后相同）。
        // 直接不压缩：装载快，包体几乎不变。
        jniLibs.useLegacyPackaging = false
    }

    androidResources {
        // ONNX 模型已在磁盘上是压缩过的 protobuf，再 deflate 只省 1~2%，
        // 却要在装载时解压到内存。
        //
        // `txt` 也在列表里，原因不同：**aapt 默认对 txt 做 deflate，
        // 而 AssetManager.openFd() 打不开压缩条目**。R16 的「截图识别完全无法使用」
        // 就是因为它：openFd 抛 FileNotFoundException，异常被吞成一句字符串，
        // release 包上模型加载失败而 debug 包正常（debug 不压缩资源）。
        //
        // 统一 all-Stored，并由 qc/check_ocr_assets.py 在打包后校验，
        // 避免同类问题再次只在 release 上复现。
        noCompress += listOf("onnx", "txt")

        // 裁剪 PDFBox 的非中文 CMap（fontbox 自带的 CJK 编码表）。
        //
        // 实测这些资源未压缩共 4.42MB，其中日文（UniJIS/Adobe-Japan1/Japan2/RKSJ）
        // 约 0.6MB、韩文（UniKS/Adobe-Korea1/KSC/UHC）约 0.35MB。课表导入只会遇到
        // 简体中文 PDF，这两族永远不会被加载。
        //
        // 为什么可以安全裁：万一某个 PDF 真的引用日/韩 CMap，文字层会缺字 ——
        // 但现有链路在 `structureBroken` 或「文字块 < 8」时会自动回落 OCR，
        // 功能不受影响，只是那类文件变慢。中文相关（Identity-*、UniGB-*、GBK*、
        // GBpc/GB-EUC、Adobe-GB1-*）与繁中（B5pc/ETen/CNS/HKscs）一律保留。
        //
        // pattern 匹配的是**文件名**（不含路径），上述名字在资源里唯一，不会误伤。
        ignoreAssetsPatterns += listOf(
            "UniJIS-*",
            "Adobe-Japan1-*",
            "Adobe-Japan2-*",
            // RKSJ 系（日文 Shift-JIS 编码）：`*RKSJ-*` 通配在 aapt 里不命中，逐个枚举
            "83pv-RKSJ-H",
            "90ms-RKSJ-H", "90ms-RKSJ-V",
            "90msp-RKSJ-H", "90msp-RKSJ-V",
            "90pv-RKSJ-H", "90pv-RKSJ-V",
            "Add-RKSJ-H", "Add-RKSJ-V",
            "Ext-RKSJ-H", "Ext-RKSJ-V",
            "UniKS-*",
            "Adobe-Korea1-*",
            "KSC*"
        )
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // 解析器全是正则启发式，靠手点回归太慢 —— 23 份样本做成 JVM 单测，秒级跑完
    testImplementation("junit:junit:4.13.2")
    // 单测里用真的 org.json（Android 的 stub 一调用就抛 "not mocked"）
    testImplementation("org.json:json:20240303")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // 进程级前后台判断：用于诊断日志的会话快照时机。
    // 原来用 Activity 计数自己数，多窗口/画中画下会算错；这个库由官方维护该逻辑。
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")

    implementation("androidx.compose.ui:ui:1.7.5")
    implementation("androidx.compose.ui:ui-graphics:1.7.5")
    implementation("androidx.compose.ui:ui-tooling-preview:1.7.5")
    implementation("androidx.compose.foundation:foundation:1.7.5")
    implementation("androidx.compose.animation:animation:1.7.5")
    implementation("androidx.compose.material3:material3:1.3.1")

    implementation("androidx.room:room-runtime:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")


    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // PDF 文字层抽取（电子版课表直接读文字，比渲染成图再 OCR 又快又准）
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // 中文 OCR：PP-OCR 模型（assets/ocr/）+ ONNX Runtime，全离线。
    //
    // 换掉 ML Kit 的原因只有体积：bundled 版靠 libmlkit_google_ocr_pipeline.so
    // 撑起识别，那一个文件 39.13 MB（四 ABI），占 APK 的 83%。
    // 现在 det 1.83 + rec 4.49 + 字典 0.03 + ORT mobile（arm64 4.51）≈ 10.9 MB，
    // 且不需要 GMS、不联网、国产机可用。
    //
    // 体积从 47.37 MB 降到约 15 MB。要达到 5 MB 只能用在线 OCR（-Pocr=online），
    // 但那需要 Play 服务，国产机装不了，所以不走那条路。
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")

    debugImplementation("androidx.compose.ui:ui-tooling:1.7.5")
}
