package com.lbzz.componentlibrary.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 三种出图档：原图 / 增强（灰） / 文字（白底黑字）。 */
internal enum class EnhanceMode(val label: String) {
    Original("原图"),
    Gray("增强"),
    Text("文字"),
}

/**
 * 裁切与增强，全部在端上算，不依赖 OpenCV：
 *
 * - 裁切＝四点透视变换（`Matrix.setPolyToPoly`，系统绘图层直接做双线性采样）；
 * - 增强＝先把光照除平，再按直方图两端拉满，最后做一次局部对比度提升（CLAHE 思路）；
 * - 文字＝在除平之后直接做局部自适应二值化（Sauvola）：字压纯黑、纸面推纯白，
 *   像扫描全能王那样白底黑字，但**字还是原图的字**，不改位置、不换字体。
 *
 * 「增强」对付阴影、台灯偏色、木桌反光；「文字」追求扫描件那种干净白底。
 *
 * 注意：内部全流程只在 0–255 的**亮度**上算，最后一步才打包成 ARGB。
 * 之前把反锐化接在打包后的 ARGB 整数上，几十万的值当亮度算，整幅直接成噪点，
 * 识别器只认出个「o」——别再往打包值上做像素运算。
 */
internal object DocImage {

    /** 一次处理的边长上限：再大只是徒增内存与耗时，OCR 用不到。 */
    const val MAX_SIDE = 2400

    /** 解码照片时的边长上限：比出图上限大一档，给透视裁切留足原始像素。 */
    const val PHOTO_SIDE = 3200

    /** 连拍挑片时算清晰度的短边上限：再大只是多花时间，「糊没糊」这个尺寸已经分得很开。 */
    private const val SHARP_SIDE = 480

    /** 检测到的角点落在卡套外缘，内缩一点点才不会带进桌面。 */
    private const val INSET = 0.02f

    /** 背景估计的分块边长（像素）；块越大越只保留低频光照。 */
    private const val BG_BLOCK = 12

    /** 裁出来的卡面短于这个边长就放大一档：证件在照片里往往只占一小块，字太小认不准。 */
    private const val MIN_CROP_SIDE = 1600

    /**
     * 估焦距用的比例：手机主摄等效 26mm、4:3 画面时，f ≈ 0.75 × 画面**长边**。
     *
     * 26mm 等效 ÷ 43.267mm 全画幅对角线 = 0.6012，4:3 画面对角线 = 长边 × 1.25，
     * 两个常数合起来 0.7515 —— 这个 0.75 天生是「÷ 长边」的口径，不是「÷ 宽度」。
     * 竖拍时 width 是短边，早先按 width 代入，实际用到的 f 只有真值的 0.75 倍，
     * 斜拍 35° 时会把纸张宽高比估宽 8.5%，出图纵向被压掉一截（实测 3~8%），
     * 平拍时看不出来（平拍结果与 f 无关），所以一直没暴露。
     *
     * 这个值只影响「斜拍时纸张的真实宽高比」。焦距误差 20% 在斜拍 35° 时约带来
     * 4.5% 的比例误差、50° 时 10% 以上，所以口径必须对。
     */
    private const val FOCAL_RATIO = 0.75f

    /** 度量纠正算出来的宽高比落在这个范围外就当作算飞了，退回四边最长的口径。 */
    private const val ASPECT_MIN = 0.3f
    private const val ASPECT_MAX = 3.2f

    /** 纸面上缘翘起的拉直参数。
     *
     * 单应只能把直线映成直线：纸面本身翘起来时（实测同一张纸，正文印刷横线是 -0.04°，
     * 顶端标题却是 -1.85°，把两个方向的行线映回原照片也不平行），单应无论取哪四个角都修不平。
     * 扫描全能王做的也不是重排版（逐行归一化后行位置差 ≤2%），它就是把这股翘曲拉直了。
     * 这里只拉顶端那一条单行：上沿、下沿同向同幅才算「整行被搬动」，往下线性收敛到零 ——
     * 正文一列不动，行距不会被搞乱（逐位硬搬会破坏行距、公式行还出重影，已否；
     * 正文的倾角改由 [levelLines] 用连续剪切场处理，不动行距）。
     */
    private const val CURL_TAPER = 0.12f

    /**
     * 量这一行的形状用「逐列墨重心 + 滑动平均」，滑窗取图宽的 7%。
     *
     * 纸面的翘曲不是抛物线：先按抛物线（二次拟合）修，倾角是拉平了，
     * 却留下 ±6px 的波浪（标题 13.8px 峰峰，肉眼就是「一排字在起伏」）。
     * 改成直接量每一列墨的真实重心，滑窗把单个字形（括号、上下标）的影响摊平，
     * 得到的就是这一行真正被搬动的形状。
     */
    private const val CURL_SMOOTH = 0.07f

    /** 位移峰峰小于这个像素数就不动：低于它的收益不抵重采样的插值损失。 */
    private const val CURL_MIN_PEAK = 2.5f

    /** 上沿下沿的斜率差超过这个比例就算「不平行」（字高在变），不当整行搬动。 */
    private const val CURL_PARALLEL = 0.35f

    /** 拉直的位移上限（相对页高）：超过就是量飞了，宁可不修。 */
    private const val CURL_MAX_SHIFT = 0.04f

    /**
     * 页顶那一整带的**倾角**修正上限（相对 1）。2.6° 以外多半量到别的东西了，宁可不转。
     *
     * 页面上缘翘起来时，那一带不是「弯」而是**整行被转了一个角度**：实测标题一行 1545px
     * 左边低、右边高，抬升 45px（-29‰），上沿下沿还严丝合缝地平行（差 4%）。
     * 以前只修波浪、把倾角当「转正的残量」减掉，于是标题一直是斜的——用户说的
     * 「第一行的标题要根据整个文档水平线排列」就是这个。扫描王同一行歪 52px，比我们更狠。
     */
    private const val CURL_TILT_MAX = 0.045f

    /** 页顶块里「续行」的判据：离上一带不超过这么多像素，且窄于这个比例（相对图宽）。 */
    private const val CURL_MERGE_GAP = 24
    private const val CURL_MERGE_WIDE = 0.45f

    /**
     * 逐行转平的参数（见 [levelLines]）。
     *
     * 页顶拉直只管页顶那一带，正文的倾角它管不到。同一张照片与扫描王逐行对量：
     * 我方正文写的是 -9.6 / -19.0 / -21.3 / -34.9‰（末端上翘 2°），扫描王对应行
     * 全在 -0.4 / 0.0 / -1.3‰——**它是把每一行都转平了**，我方没做，用户说的
     * 「一些题很明显没有在水平方向上对齐」就是这段中下页。
     *
     * 做法：行带按候选斜率剪切，量「行投影方差」的峰（与字形、公式无关：
     * 一行字剪平以后墨全落在同一段行上，投影最尖）。逐带取峰得到倾角，沿 y 插值成
     * 连续场再剪切——不能逐带硬搬：带与带之间硬跳会把行距压扁，公式行还会出重影
     * （以前逐行硬平移就是这么失败的）。
     *
     * 倾角场**按行常值**（用户要求「每一行直接对准水平线」）：一条行带从头到尾用同一个倾角，
     * 带内一个像素都不变——上一版把平滑窗收到 45px，比一行字还矮，同一行的上沿和下沿用了
     * 不同倾角，字被纵向撕开，看上去比不平还扭曲。换值只发生在两行之间的空白里，
     * 空白里怎么变都看不见内容。
     */
    private const val LEVEL_TILT_MAX = 0.040f

    /** 拟合出的场整幅最大 |倾角| 低于这个值就不动：量不出歪斜时别做无谓重采样。 */
    private const val LEVEL_MIN_MEDIAN = 0.002f

    /** 行宽至少占图宽这么多才拿来量倾角（短行、零碎答案行不参与）。 */
    private const val LEVEL_W_MIN = 0.20f

    /** 剪切锐度峰 / 平均值的下限：低于它说明这一带没有可分辨的直线，弃用。 */
    private const val LEVEL_PEAK_MIN = 1.35f

    /**
     * 拆行：题干和选项常被分式、上下标在 y 上连成一带（实测 Q7 的题干分式一直下伸到选项行里），
     * 一带只量出一个「平均倾角」，会把两行都修歪。只有「连续 [LEVEL_VALLEY_ROWS] 行墨量低于
     * 带峰 [LEVEL_VALLEY_REL]」才算两行之间的真空白。阈值取 25%、谷深 2 行：去过扫描王那张
     * （已知全平）做噪声标定，18%/4 行会把「题干分式下伸」判成不是谷、两行并成一带量出一个
     * 平均倾角；25%/2 行拆得开，且在全平图上不误切（拆错也只是多量一行）。
     */
    private const val LEVEL_VALLEY_REL = 0.25f
    private const val LEVEL_VALLEY_ROWS = 2
    private const val LEVEL_MIN_PIECE = 0.45f

    /**
     * 合回：同一个公式被浅谷劈成两块、但两块倾角差不到 [LEVEL_MERGE_Q] 且紧挨着，就并回一条。
     * 否则行中间会换倾角——那正是上一版「字被撕开」的样子。
     */
    private const val LEVEL_MERGE_Q = 0.0025

    /**
     * 连续倾角场的带宽（占页高），局部一次拟合的 tricube 核半径。
     *
     * 纸是连续曲面，`v(x, y) = q(y)·(x − cx)` 里 q 一跳，整幅就出现台阶，台阶高随
     * |x − cx| 线性放大——这就是「前三题还行、越往下越挤、右边最重」。所以 q(y) 必须连续。
     * 判决台（把已知全平的页人为做歪到已知 q，再反演，误差应为 0）上：
     * 逐带 6.15‰、带宽 0.06 是 9.81‰、0.09 是 **2.40‰**、0.12 是 2.43‰、0.20 是 2.71‰。
     */
    private const val LEVEL_FIT_BW = 0.09f

    /**
     * 连续性保险：拟合场每行 |Δq| 的上限，按页边缘每行允许挪几像素算（0.5px/行）。
     * 局部拟合本身已连续，这一步只防拟合里残留台阶；取 0.5 而不是更紧，是为了不削掉真弯曲。
     */
    private const val LEVEL_FIELD_RATE = 0.5

    /** 倾角搜索：粗搜步长与范围（±0.045），细搜在峰附近再走 0.001 一档。 */
    private const val LEVEL_STEP = 0.005f
    private const val LEVEL_STEPS = 9
    private const val LEVEL_FINE_STEP = 0.001f
    private const val LEVEL_FINE_STEPS = 2

    /**
     * 去畸变内核开关：true 走「粗场 + 局部片」两级二维场（[levelField]），
     * false 退回上一版「逐带量倾角 + 局部一次拟合」（只有线性剪切，做不出下垂）。
     */
    private const val LEVEL_FIELD2 = true

    /**
     * 粗场：场模型 `D(x,y) = B(y)·u + C(y)·u²`（u = (x−cx)/cx），B 是左右差的一半、
     * C 是下垂。拟合范围只取真正有文字的上下界，否则纸底那条长黑边会把最后几条带拽飞。
     */
    /** 高斯基个数。带距 = 文字高度 / K；加密到 20 实测会过拟合（相邻两带反向拉，字被压扁）。 */
    private const val FIELD2_K = 12

    /** 曲率惩罚：罚系数序列的二阶差，权重乘在尖锐度上（`score·(1 − λ·curv)`）。 */
    private const val FIELD2_LAM = 0.02

    /** 单点位移上限（像素）。纸再弯，超过这个数就是量飞了。 */
    private const val FIELD2_DMAX = 72f

    /** 打分时 x 方向分几箱。箱内 D 的变化不到 1px，对「行投影最尖」这个判据没有影响。 */
    private const val FIELD2_BINS = 40

    /**
     * 打分时隔几行取一行。场在 y 上由高斯基平滑，取一半行不改变最优解；
     * 整页逐行打分在真机上要三秒以上。掩膜总数守卫按同样的取样行算，不能混。
     */
    private const val FIELD2_ROW_STEP = 2

    /** 局部片：片高 / 步进（都按行距算），每片位移上限（像素，远小于半个行距）。 */
    private const val FIELD2_SLAB = 1.7f
    private const val FIELD2_STRIDE = 0.55f
    private const val FIELD2_CAP = 15f

    /**
     * 左右边缘位移场的纵向斜率上限（像素/行，即相邻两行的纵向缩放差不超过 6%）。
     *
     * 判决台把已知全平的页人为压扁一段再反演：不限斜率时位移场会为了多榨尖锐度在接缝处
     * 反向拉（±15px 的两片挨在一起就是 1px/行以上），字被压扁还会漏出白缝；封到 6% 后
     * 同一段被摊成几十行内的缓坡，肉眼看不出来。真实纸弯的量级是每行 0.03px 上下，
     * 上限不削弯曲，只挡「折叠」。
     */
    private const val FIELD2_RAMP = 0.06

    /** 坐标下降的试探网格（相对当前趟的步长，单位：像素）。 */
    private val FIELD2_GRID = doubleArrayOf(
        -8.0, -4.0, -2.0, -1.0, -0.5, -0.2, 0.0, 0.2, 0.5, 1.0, 2.0, 4.0, 8.0,
    )

    /**
     * 左边缘剪切的参数：分多少块量、位移上限（相对图宽）、够不着就不动、块间台阶上限。
     *
     * 这张纸的左边一路从 102px 漂到 131px（1.6% 图宽），扫描王同 28px：单应把纸摆正了，
     * 字列还是斜的，于是每一行的左边都不齐、标题还戳在外面。逐块量、逐行平移能把它拉成一根竖线。
     * 但「居中的标题」「缩进的段落」也会让左边逐块变化——那种是排版本身，
     * 判据是块间台阶（[COLUMN_MAX_STEP]）：拍照斜是连续漂移，排版是台阶。
     */
    private const val COLUMN_BLOCKS = 24
    private const val COLUMN_MAX_SHIFT = 0.03f
    private const val COLUMN_MIN_SPREAD = 4
    private const val COLUMN_MAX_STEP = 0.004f

    /** 纸面外的黑边最多往里裁这个比例（相对边长）：框点略偏出纸边时，边上的黑条就这么清掉。 */
    private const val DARK_EDGE_MAX = 0.02f

    /** 局部对比度（增强档用）：分几块、每块直方图截到多少倍均值。 */
    private const val CLAHE_TILES = 8
    private const val CLAHE_CLIP = 2.5f

    /**
     * 局部自适应二值化（Sauvola）的邻域半径：按最短边取，约等于一个字的高度。
     *
     * 固定像素值不行——裁出来的图从 1600 到 2400 都有，半径不跟着缩放，字大了就被整块判墨。
     */
    private fun sauvolaRadius(width: Int, height: Int): Int =
        (min(width, height) / 48).coerceIn(12, 48)

    /**
     * 纸纹层的「本地纸面」半径：比笔画和底纹都大得多，只跟踪光照和印刷的宽渐变。
     *
     * 卡片上有一层印刷的灰色渐变（这幅样张实测从 x=1200 往右整片偏灰），它在细尺度上均匀、
     * 在大尺度上明显。用大半径均值当分母除一下，渐变就被抹平、细纹路原样留下——
     * 这就是「灰底滤掉、纸纹留住」的切法。半径取短边的 1/12（1515 的样张上是 126），
     * 比一条笔画的几十倍还宽，所以笔画不会被当成背景减掉。
     */
    private fun coarseRadius(width: Int, height: Int): Int =
        (min(width, height) / 12).coerceIn(40, 120)

    /** Sauvola 的灵敏度：越大越容易判成墨。0.10 在证件上既不丢浅压印的细笔画、也不吃纸面浮雕。 */
    private const val SAUVOLA_K = 0.10f

    /**
     * 判墨的取样半径（格）：小窗取「这一笔自己有多黑」，大窗取「旁边纸有多白」。
     *
     * 这张卡是手机拍的、整页虚焦（竖线 10~90% 过渡中位 6.75px），所以一笔的分界不能用
     * 全局或局部均值来定：均值会被旁边的字拖低，浅笔画（A1 的「1」）正好落在阈值下面，
     * 整段断掉；浓笔画又切在虚边外圈，胖一圈并把「A」的白三角、「重」的横缝糊死。
     * 取「这一笔自己的半高」当边界，深浅两头的笔画才都落在各自真实宽度上。
     */
    private const val INK_PEAK_RADIUS = 2
    private const val INK_PAPER_RADIUS = 7

    /**
     * 比旁边纸白只暗这么多级以内的，一律算纸纹（纸纤维比纸白暗 20~45 级，真笔画 60 以上）。
     *
     * 这是判墨现在唯一的一道闸。以前还叠了「5×5 内最暗点也够黑」和「落在笔半高线以下」两道相对闸，
     * 实测那就是整页断笔的根源：笔画沿长度方向有明暗，浅处整段凑不出深点、也够不到半高线，
     * 被当纸纹整段挖掉（「A」左腿、小字竖钩、表格线都断在这里）。
     * 只留这一道绝对判据后，笔宽由 Sauvola 的边界决定，深浅两头都不再整段丢；
     * 纸纹仍被它挡住，[INK_BLOB_AREA] 那套结构判据再兜一层。
     */
    private const val INK_MIN_DEPTH = 55

    /** 面积不超过这么多像素的孤立块当麻点清掉；真笔画最小的偏旁也远大于它。 */
    private const val INK_SPECK_AREA = 6

    /**
     * 小块（面积小于此值）要保住，必须「挨着成块的墨」或者「够黑」。
     *
     * 半高线是相对判据，判不了「这一块是纸还是墨」：页边、纸缝、胶印麻点也能比纸暗 60~100 级，
     * 与浅笔画（「A」左腿下半段只暗 35 级）的量级完全重叠。唯一分得开的是结构——
     * 真笔画连着字（成片的大块），纸纹和脏点孤零零浮在空白里。
     * 所以放着不管就是页边一地黑点（用户说的「背景没处理好」），一刀切又会啃掉浅笔画。
     */
    private const val INK_BLOB_AREA = 300

    /** 再小再孤立，只要比纸暗这么多级就还是真墨（顿号、字内点、钢印碎片），留着。 */
    private const val INK_BLOB_DEEP = 110

    /**
     * 半径（像素）：离成块的墨这么近以内算「挨着字」。
     *
     * 实测必须给到 14：虚焦下浅笔画会断成一两段碎块，与字身只隔一两个像素。
     * 半径小到 3 时，「A」左腿的末段（23px、离字身 2px）被判成孤立脏点删掉，字缺一笔；
     * 给到 14 就保得住，而页边真正的脏块离最近的墨都有 80px 以上，不受影响。
     */
    private const val INK_BLOB_NEAR = 14

    /**
     * 断口续笔：源图里浅笔画（「A」左腿下半段只比纸暗 35 级）会被判据从中间掐断，
     * 剩下的末段碎块离字身一步之遥、孤零零浮着，肉眼看着就是缺一笔。
     * 这类断口没法靠亮度补（与纸纹同量级，见 [INK_MIN_DEPTH]），只能按结构接：
     * 碎块本身是什么形状、朝哪边、接触点是不是一道细笔画、断口沿途有没有浅墨。
     */
    private const val INK_BRIDGE_SMALL = 80

    /** 算作「笔画末段」的最小面积；更小的是麻点，不接（也用作细笔画窗口的像素下限）。 */
    private const val INK_BRIDGE_MIN = 8

    /** 够这个面积的块算「字身」，可以当续笔的落点；再小的是另一个碎块，不能接。 */
    private const val INK_BRIDGE_BIG = 150

    /**
     * 断口最长多少像素。
     *
     * 实测「A」的左腿末段离字身 13.4px，给 15 刚好接上；再放宽就会把字与字之间的空隙也连起来。
     */
    private const val INK_BRIDGE_REACH = 15

    /** 断口沿途的「这里有浅墨」判据：比纸白暗超过 [INK_BRIDGE_SOFT_GATE] 级、且比本地点暗 [INK_BRIDGE_SOFT_FLOOR] 级。 */
    private const val INK_BRIDGE_SOFT_GATE = 40
    private const val INK_BRIDGE_SOFT_FLOOR = 20

    /** 断口沿途必须有这么大比例的像素「确实有浅墨」，纯白断口不接。 */
    private const val INK_BRIDGE_FILL = 0.6f

    /** 碎块自身主轴与断口方向的 |cos| 下限：碎块必须指向断口，不是斜着蹭在旁边。 */
    private const val INK_BRIDGE_ALIGN = 0.80f

    /**
     * 接触点处字身在一个 9×9 窗口里的像素上限（≈ 直径 9.4px 的圆）。
     *
     * 续笔只能接在细笔画上；落在字身的厚块或两笔交汇的疙瘩里，画出去就是一根毛刺。
     * 下限 8（更少说明接触点本身太细、不可信），上限 69。
     */
    private const val INK_BRIDGE_THIN_MAX = 69

    /**
     * 「窄笔画」的行内宽度上限（像素）：不超过补线宽度 3px 的两倍。
     *
     * 只用来把落点从拐角挪回笔画中线（见 [refineLanding]）——3px 的笔画、2px 的细线都算窄；
     * 横梁、表格线、边框那种十几像素以上的连续段一律不算。
     */
    private const val INK_BRIDGE_NARROW = 6

    /** 碎块自身的平均暗度下限：比纸暗不到这么多级的是灰尘，不是笔画末段。 */
    private const val INK_BRIDGE_DEPTH = 40

    /**
     * 补线宽度：中线 + 上下左右各一格（合计 3px，按真实法向算，与笔画朝向无关）。
     *
     * 这个宽度是跟**出图渲染**对应的：出图是「3 抽头模糊 + 压实」，2px 宽的线每一列都落在
     * 边缘上，模糊后最深处只剩 46/255 的灰，压在字身上就是一根浅划痕、明显比字细；
     * 3px 才有一列实心黑核，渲染后与字身笔画同墨（实测补线灰 45.7→31.8，字身 1.3）。
     *
     * 为什么不能用「朝垂线方向偏两格」来凑 3px：斜笔画上那样铺出来的法向宽度只有 2.1px，
     * 照样没有黑核。按 4 邻域铺才保证任何走向都是 3px；再粗到 3x3 方盘就开始发胖、
     * 拼缝鼓包（见 FEATURE-CHECKLIST）。
     */
    private fun paintStroke(mask: BooleanArray, x: Int, y: Int, width: Int, height: Int) {
        mask[y * width + x] = true
        if (y > 0) mask[(y - 1) * width + x] = true
        if (y < height - 1) mask[(y + 1) * width + x] = true
        if (x > 0) mask[y * width + x - 1] = true
        if (x < width - 1) mask[y * width + x + 1] = true
    }

    /**
     * 「压实」指数：糊出来的墨量 `w` 按 `(w/255)^p` 往黑里压，p<1 就是压暗中间调。
     *
     * 0.65 是把笔宽锁在 2.83px 的那档里最黑的一档（再松 0.05 就会把整圈虚边算成墨，
     * 笔宽跳到 4.00px、带墨 18.8%）。实测带墨 13.1%→14.4%（扫描王 13.9%），
     * 四个字格 9.8/12.1/10.8/18.6 → 10.7/13.2/11.8/20.4（扫描王 9.9/12.2/11.2/19.9）。
     */
    private const val INK_SOLID_POWER = 0.65f

    /** 表格线的最短长度占比：撑不满这么长一段的墨不算线，是字。 */
    private const val RULE_MIN_SPAN = 0.25f

    /** 线的最厚像素数；更厚的是色块或糊成一片的区域，不当线重画。 */
    private const val RULE_MAX_THICK = 18

    /**
     * 判断「有东西穿过这条线」的长度倍数：墨段比 `线厚 × 2 + RULE_CROSS_TOL` 还长才算。
     *
     * 用倍数而不是「线厚 + 几格」：纸纹浮雕会让线自己的墨段厚出四五格（那不是穿过），
     * 而真的字形、竖笔穿过时墨段至少是一个字高（40px 以上），两者差一个数量级，按倍数分得开。
     * 分错的两头都难看：判成穿过 → 原毛边留着；判成干净 → 把字擦掉一截。
     */
    private const val RULE_CROSS_TOL = 4
    /** 重画一条线所需要的最小亮度落差；比这浅的不算线（纸纹、浅压印）。 */
    private const val RULE_MIN_DEPTH = 30

    /** 认线的连续墨段里允许跨过的空隙（纸纹/虚焦造成的断点）。 */
    private const val RULE_RUN_GAP = 6

    /** 纸面底色：纸最亮处落在这里（扫描王是 251），再往下按本地落差压暗。 */
    private const val INK_TEXTURE_BASE = 252

    /** 纸纹层最多压暗这么多级，所以底纹永远是浅灰、不会成黑块。 */
    private const val INK_TEXTURE_AMP = 14

    /** 纸纹层的斜率：本地落差（大半径归一后的暗度）每 1 级，纸面压 2 级。 */
    private const val INK_TEXTURE_GAIN = 2.0f

    /** 纸面麻点面积小于这个值就清掉（长条按 [BLEED_MIN_SPAN] 保护）。 */
    private const val BLEED_MIN_AREA = 90
    private const val BLEED_MIN_SPAN = 60

    /**
     * 转正的搜索范围与精度（度）。
     *
     * 手持拍摄的倾斜一般在 3° 以内，6° 已经够宽；更大的歪斜该用「旋转 90°」或重拍，
     * 硬转只会把四角转出白边、还得再裁一刀。
     */
    private const val DESKEW_LIMIT = 6f
    private const val DESKEW_COARSE = 0.5f
    private const val DESKEW_FINE = 0.1f

    /** 小于这个角度就不转：插值会把细笔画糊掉，不到 0.15° 的收益不值这笔开销。 */
    private const val DESKEW_MIN = 0.15f

    /** 估角时按这个步长抽样（缩小到 1/4），够准也够快。 */
    private const val DESKEW_SAMPLE = 4

    /**
     * 内容框：一行里两段墨相距超过图宽的这个比例就算两段；短于 [CONTENT_KEEP_RATIO] 的段当边缘杂点。
     *
     * 卡的透印、桌面碎点在行里都是三五十像素的孤段，正文/表格线/条码是长段。
     */
    private const val CONTENT_GAP_RATIO = 0.03f
    private const val CONTENT_KEEP_RATIO = 0.08f

    /** 内容框四周留白（相对边长），别把字的边贴死。 */
    private const val CONTENT_PAD = 0.015f

    /**
     * 整页出图外面再补的一圈白框（相对短边）。
     *
     * 扫描王那份同文档出图，标题离上边缘是页高的 2.7%；纸本身只留了 1.6%，
     * 那一点差就是它补的白框。补上以后两边版心一眼能对上，纸外残留的像素也被推到框外。
     */
    private const val PAGE_FRAME = 0.015f

    /**
     * 页顶留白至少要有页高的这个比例（见 [settlePage]）。
     *
     * 扫描王那份同文档出图，标题离上边缘 2.7%；这里取同一个量级当兜底下限，
     * 真正起作用的是「顶部留白不得窄于左侧留白」——版心四个角对上，一张纸才像一张纸。
     */
    private const val PAGE_TOP_MIN = 0.027f

    /** 只处理两端这个比例的竖条里的脏东西（相对图宽）。 */
    private const val EDGE_ZONE = 0.10f

    /** 孤立块的判据：外接框外扩这么多（相对图宽）还碰不到别的墨，就算孤立。 */
    private const val EDGE_HALO = 0.03f

    /** 判孤立时页面最外这一圈（相对图宽）不算邻居：那是照片边和旋转带的插值灰。 */
    private const val EDGE_SKIP = 0.008f

    /**
     * 超过这么多像素的连通块不当「孤立块」清：表格框线、条码、正文的粗字都在这个量级以上。
     * 透印那种小块一般是两三千像素。
     */
    private const val EDGE_BLOCK_MAX = 12000

    /** 一行/一列里墨覆盖到这个比例就算「照片边」，一层层往里清。正文一行连 20% 都到不了。 */
    private const val EDGE_LINE_COVER = 0.80f

    /** 清边线时至少给图留这么多行/列，别把整张图清空（相对边长）。 */
    private const val EDGE_LINE_MIN = 0.006f

    /** 反锐化的模糊窗口（奇数）：3 像素够补回双线性插值抹开的边，再大就出光晕。 */
    private const val SHARPEN_WINDOW = 3

    /** 反锐化的过冲比例：增强档轻一点，太狠会出白边光晕。 */
    private const val SHARPEN_GAIN_GRAY = 0.55f

    /** 灰度差小于这个值就算平坦区，不锐化——否则纸面噪点会被放大成麻点。 */
    private const val SHARPEN_FLOOR = 3

    /** 光照除平后的纸面亮度：`v × 210 / bg`，纸面固定被抬到 210，出图的灰度上下限按它取值。 */
    private const val PAPER_LEVEL = 210f

    fun quadToPixels(quad: FloatArray, width: Int, height: Int): FloatArray =
        FloatArray(8) { i ->
            if (i % 2 == 0) quad[i] * width else quad[i] * height
        }

    /** 四个角一起往中心收 [ratio]（0–1），用于吃掉卡套/纸边。 */
    fun inset(quad: FloatArray, ratio: Float = INSET): FloatArray {
        val cx = (quad[0] + quad[2] + quad[4] + quad[6]) / 4f
        val cy = (quad[1] + quad[3] + quad[5] + quad[7]) / 4f
        return FloatArray(8) { i ->
            val center = if (i % 2 == 0) cx else cy
            quad[i] + (center - quad[i]) * ratio
        }
    }

    /**
     * 四点透视裁切；角点退化或面积太小返回 null。
     *
     * 用 [Matrix.setPolyToPoly] 的 4 点模式解单应，再交给 Skia 的 `Canvas.drawBitmap` 重采样。
     * 早先这里是自己逐像素反算的，理由写的是「交给绘图层做透视时远端不会拉开」——那条结论
     * 只对 3 点（仿射）成立，仿射做不出透视缩放；4 点模式是真单应，远端照样被拉宽。
     * 逐像素那版虽然几何正确，但一次裁切要几百万次 Kotlin 浮点运算，手机上就是秒级卡顿；
     * Skia 在原生层向量化重采样同一张图是毫秒级。扫描类 App 都是后者。
     */
    fun warp(src: Bitmap, quad: FloatArray, insetRatio: Float = INSET): Bitmap? {
        val points = quadToPixels(inset(quad, insetRatio), src.width, src.height)
        // 角点下标（不是数组下标）：0 左上、1 右上、2 右下、3 左下
        val top = distance(points, 0, 1)
        val bottom = distance(points, 2, 3)
        val left = distance(points, 0, 3)
        val right = distance(points, 1, 2)
        val edgeWidth = max(top, bottom)
        val edgeHeight = max(left, right)
        // 卡面在原照片里只占一小块时，裁出来只有几百像素宽，字细到认不清；
        // 目标矩形整体放大一档，让透视变换插值时就补上像素，比事后缩放少一次重采样。
        //
        // 尺寸算两件事：
        // 1) 长边定档：放大补齐 / 缩到上限，**一个比例管两边**，别像以前那样各管各的
        //    （整页 A4 斜拍 2696×3445 两边同时撞 2400 上限，被压成正方形）；
        // 2) 短边由「纸的真实宽高比」反算。斜拍时取四边形最长边当宽、最长边当高，
        //    等于把近端那侧的长度同时按到两个方向上：实测整页 A4 会出 0.84 的比例，
        //    而真值是 0.707 —— 出图横向被拉开 19%，字看着就是被压扁的。
        //    真实比例用「已知焦距的单张矩形度量纠正」求：方框→四边形的单应前两列
        //    乘 K⁻¹ 之后长度之比，就是平面上的宽高比。
        val aspect = metricAspect(points, src.width, src.height, edgeWidth / edgeHeight)
        val edgeMax = max(edgeWidth, edgeHeight)
        if (edgeMax < MIN_CROP_SIDE / 8f) return null
        val scale = when {
            edgeMax < MIN_CROP_SIDE -> MIN_CROP_SIDE / edgeMax
            edgeMax > MAX_SIDE -> MAX_SIDE / edgeMax
            else -> 1f
        }
        val longSide = (edgeMax * scale).roundToInt().coerceAtLeast(64)
        val width: Int
        val height: Int
        if (aspect <= 1f) {
            height = longSide
            width = (longSide * aspect).roundToInt().coerceAtLeast(64)
        } else {
            width = longSide
            height = (longSide / aspect).roundToInt().coerceAtLeast(64)
        }

        // 目标矩形四角，顺序与 quad 一致（0 左上、1 右上、2 右下、3 左下）
        val dest = floatArrayOf(
            0f, 0f,
            width.toFloat(), 0f,
            width.toFloat(), height.toFloat(),
            0f, height.toFloat(),
        )
        // 交给 Skia 一次性做透视重采样，和自己逐像素反算得到的几何完全一致（都是单应变换），
        // 但重采样在原生层按行向量化跑，整页只要几毫秒到几十毫秒；逐像素用 Kotlin 算，同样
        // 2400×1600 也要几百万次浮点运算，在手机单核上是秒级——这就是「一直停在正在裁切…」的原因。
        // 扫描全能王这类 App 走的也是这条路：一次带矩阵的 drawBitmap，不在 Java 层碰像素。
        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(points, 0, dest, 0, 4)
        if (!ok) return null

        val started = System.currentTimeMillis()
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        paint.isFilterBitmap = true
        paint.isAntiAlias = true
        // 照片整幅按矩阵画上去：四边形内部正好落在结果矩形里，四边形之外的部分被画布裁掉。
        canvas.drawBitmap(src, matrix, paint)
        Log.i(
            "DocScan",
            "裁切取样 ${src.width}×${src.height} → ${width}×${height} 用时 ${System.currentTimeMillis() - started}ms",
        )
        return out
    }

    /**
     * 用「已知焦距的单张矩形度量纠正」估纸张的真实宽高比（宽 / 高）。
     *
     * 方框（单位正方形）→ 四边形的单应 H 的前两列，左乘相机内参的逆 K⁻¹ 之后，
     * 这两列的长度之比就是平面上横竖的长度比。K 只有焦距 f 未知（主点取画面中心）。
     * 平拍时四边基本是平行四边形，结果与 f 无关；斜拍时 f 用主摄的等效焦距估，
     * 实测这张 A4 斜拍能从 0.84 拉回 0.72（真实 0.707）。
     *
     * 焦距按**长边**标定（[FOCAL_RATIO] 是「f ÷ 长边」），不是按宽度：竖拍照片
     * width 是短边，按 width 代入会少算 25% 焦距，斜拍时把纸估宽、纵向压掉。
     *
     * 算不出来（四边形退化）就退回 [fallback]（最长边之比）。
     */
    private fun metricAspect(points: FloatArray, width: Int, height: Int, fallback: Float): Float {
        val unit = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val h = homography(unit, points) ?: return fallback
        val longSide = max(width, height)
        val f = longSide * FOCAL_RATIO
        val cx = width / 2f
        val cy = height / 2f
        fun column(hx: Float, hy: Float, hz: Float): Double {
            val x = (hx - cx * hz) / f
            val y = (hy - cy * hz) / f
            return kotlin.math.sqrt((x * x + y * y + hz * hz).toDouble())
        }
        val a1 = column(h[0], h[3], h[6])
        val a2 = column(h[1], h[4], h[7])
        if (a2 < 1e-9) return fallback
        val ratio = (a1 / a2).toFloat()
        return if (ratio.isFinite() && ratio in ASPECT_MIN..ASPECT_MAX) ratio else fallback
    }

    /**
     * 求 3×3 透视矩阵的 8 个系数（h33 固定为 1），把 [from] 四点映到 [to] 四点。
     *
     * 三点共线或四边形退化时返回 null，调用方当「框选无效」处理。
     */
    private fun homography(from: FloatArray, to: FloatArray): FloatArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = from[i * 2].toDouble()
            val y = from[i * 2 + 1].toDouble()
            val u = to[i * 2].toDouble()
            val v = to[i * 2 + 1].toDouble()
            a[i * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * u, -y * u, u)
            a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * v, -y * v, v)
        }
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-9) return null
            if (pivot != col) {
                val swap = a[pivot]
                a[pivot] = a[col]
                a[col] = swap
            }
            val divisor = a[col][col]
            for (c in col..8) a[col][c] /= divisor
            for (r in 0 until 8) {
                if (r == col) continue
                val factor = a[r][col]
                if (factor == 0.0) continue
                for (c in col..8) a[r][c] -= factor * a[col][c]
            }
        }
        return FloatArray(8) { a[it][8].toFloat() }
    }

    /** 按顺时针角度旋转（只支持 0/90/180/270）。 */
    fun rotate(src: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return src
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /**
     * 清晰度分数：连拍挑片用。
     *
     * 缩到短边 [SHARP_SIDE] 以内再算相邻像素灰度差的平方和：全尺寸算一次要几百毫秒，
     * 缩到这个尺寸只剩几毫秒，而「糊没糊」在这里已经分得很开（手抖的模糊是低频的）。
     * 分数越大越锐。
     */
    fun sharpness(src: Bitmap): Double {
        val ratio = SHARP_SIDE.toFloat() / min(src.width, src.height)
        val small = if (ratio >= 1f) src else Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).roundToInt().coerceAtLeast(1),
            (src.height * ratio).roundToInt().coerceAtLeast(1),
            true,
        )
        val w = small.width
        val h = small.height
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== src) small.recycle()
        val gray = IntArray(w * h) { i ->
            val c = pixels[i]
            (((c and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + ((c shr 16) and 0xFF) * 29) shr 8)
        }
        var score = 0.0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val g = gray[row + x]
                if (x + 1 < w) {
                    val d = g - gray[row + x + 1]
                    score += d * d
                }
                if (y + 1 < h) {
                    val d = g - gray[row + x + w]
                    score += d * d
                }
            }
        }
        return score / (w * h)
    }

    /** 等比缩到 [maxSide] 以内；已经够小就原样返回。 */
    fun scaleDown(src: Bitmap, maxSide: Int = MAX_SIDE): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src
        val ratio = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).roundToInt().coerceAtLeast(1),
            (src.height * ratio).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * 出图。[EnhanceMode.Original] 直接返回入参（调用方不要再回收它），
     * 其余两档返回新位图。
     */
    fun enhance(src: Bitmap, mode: EnhanceMode): Bitmap {
        if (mode == EnhanceMode.Original) return src

        val width = src.width
        val height = src.height
        val size = width * height
        var pixels = IntArray(size)
        src.getPixels(pixels, 0, width, 0, 0, width, height)

        // 1. 灰度
        var gray = IntArray(size)
        for (i in 0 until size) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (r * 77 + g * 150 + b * 29) shr 8
        }

        // 2. 光照除平：v / bg × 210，阴影、木桌反光被压平
        var bg = background(gray, width, height)
        var flat = IntArray(size) { min(255, gray[it] * 210 / max(8, bg[it])) }

        // 3. 文字档：中值去麻点 → 转正 → 局部自适应判据（Sauvola）→ 连续成墨量 → 纸纹出图。
        //    不做整幅黑白化：判据只决定「这块墨有多重」，出图时字芯到黑、浅笔画到深灰、
        //    底纹留在浅灰（见 [renderSoft]）。整幅硬二值化会让底纹和字变成同一种颜色——
        //    判进去的是黑块、判掉的是缺笔，用户两样都报过。
        //    阈值逐像素按邻域算：T = m × (1 + k × (s / R − 1))，m 是邻域均值、s 是邻域标准差。
        //    平坦的纸面 s 小 → 阈值贴着纸面，留白；笔画处 s 大 → 阈值顶到纸面之上，才算墨。
        //    这一档不需要直方图拉伸和 CLAHE，提前返回也省下几十 MB。
        if (mode == EnhanceMode.Text) {
            // 文字档接下来只在 flat 上算，原图、灰度、背景这三份（每份几 MB 到十几 MB）先放掉，
            // 免得后面几次全图数组叠加的临时内存把堆顶爆。
            pixels = IntArray(0)
            gray = IntArray(0)
            bg = IntArray(0)
            // 3a. 中值 3×3 去处纸面的网点和喷墨麻点。
            //     证件纸本身印着防伪花纹，手机拍下来是一层灰麻点，二值化会把连成片的麻点一起判成墨，
            //     整页看着像蒙了脏灰。中值只掐掉比周围暗、又只有一两个像素的细节，笔画比它粗，留得住。
            flat = median3(flat, width, height)
            // 3b. 不再反锐化、也不再放大反差。
            //     上一版为了给二值化留余量，把「离纸面的距离」放大 2 倍又压了一道绝对上限，
            //     结果是浅笔画正好落在上限边上被整根判掉（用户实测「笔画缺失更严重」）。
            //     现在判据只用来决定「墨多重」，出图是连续的，不需要预先放大。
            // 3c. 先粗判倾斜：把强墨缩到 1/4，按行投影方差找「行最齐」的角度。
            //     拍摄时手机总有点歪，不转正的话整页字都是斜的，看着就不像扫描件。
            val degrees = estimateSkew(inkOf(flat, width, height), width, height)
            val work = if (kotlin.math.abs(degrees) >= DESKEW_MIN) {
                rotateGray(flat, width, height, degrees)
            } else {
                flat
            }
            // 3d. 转正后重新算阈值：旋转是插值，阈值必须落在转好之后的像素上。
            //     阈值只用来量「这块比邻域暗多少」，墨量的落点是连续的（见 [renderSoft]），
            //     所以既不用加绝对上限、也不用开闭运算整形——那两道都会把浅笔画啃掉。
            val threshold = thresholdOf(work, width, height)
            val ink = BooleanArray(size) { work[it] < threshold[it] }
            // 3d-1. 清麻点：只清「浅」的小块，实心黑的小笔画（上标负号、句点、小数点）留着。
            dropBleed(ink, work, threshold, width, height)
            // 3e. 清边缘：照片的黑边、卡套透印、压在纸边上的另一个章子，都在页面最外一圈。
            //     先清「几乎整行/整列是墨」的细边，再清「四周空着、和谁都不挨着」的孤立块。
            //     这两类都不是文档内容，留着就是脏点（用户反馈过的「边缘无关扫描噪点」）。
            dropEdgeJunk(ink, width, height)
            // 3f. 保留整页，不裁到内容框。
            //     以前是裁到内容框：纸的版心（标题上方的白边、下半页成片留白）全被切掉，
            //     出图等于把内容放大到纸边——跟「扫描全能王」并排看就是上半页对不上。
            //     同一张照片实测两版内容框只差 2.5%（用标题行宽度当尺子量的），
            //     差的那一大截全是这圈版心，不是几何算错。
            //     整页留着，内容就落在纸上该在的位置，标题上方的那段白边也就回来了。
            val rect = intArrayOf(0, height, 0, width)
            // 3g. 框点略偏出纸边时，边上会带进一条背景黑条（桌面、裤腿）。整页出图同样要清：
            //     按「整条边大段是墨」往里让一两档。
            trimDarkEdge(ink, width, height, rect)
            // 3h. 纸面上缘翘起 → 把顶端那一块（标题整行 + 折下来的续行）转正（见 [CURL_TAPER]）。
            //     这一步只改像素位置、不改尺寸，量不到就原样往下走。
            val bent = unbendTop(work, ink, width, height)
            // 3h-2. 左边拉成一列：整页内容被拍斜的那一点点（见 [alignColumn]）。
            //       放在 settlePage 之前：剪切之后「左边留白」才是最终值，顶边照着它补。
            val col = alignColumn(bent?.first ?: work, bent?.second ?: ink, width, height)
            // 3h-2b. 逐行转平：正文每行各自对准水平线（中下页残留倾角最大 2°，见 [LEVEL_TILT_MAX]）。
            //        一条行带一个倾角、带内不变，只在行间空白里换值。放在 settlePage 之前：
            //        剪切会上下挪内容，顶部留白要按最终结果补。
            val levelled = levelLines(col.first, col.second, width, height)
            // 3h-3. 版心在画布上重新落位：顶部留白补到与左侧齐（见 [settlePage]）。
            val settled = settlePage(levelled.first, levelled.second, width, height)
            val pageWork = settled.first
            val pageInk = settled.second
            val frame = max(4, (min(width, height) * PAGE_FRAME).roundToInt())
            return renderSoft(pageWork, pageInk, width, height, rect, frame)
        }

        // 4. 直方图两端拉满
        val histogram = IntArray(256)
        for (v in flat) histogram[v]++
        val low = percentile(histogram, size, 0.004)
        val high = percentile(histogram, size, 0.996)
        val span = max(1, high - low)
        val lut = IntArray(256) { v ->
            (((v - low).toFloat() / span) * 255f).roundToInt().coerceIn(0, 255)
        }
        val stretched = IntArray(size) { lut[flat[it]] }

        // 5. 局部对比度（CLAHE 思路）：整幅平滑的直方图拉伸会让小字仍然发灰，
        //    分块各自拉伸一次，笔画和纸面的差就顶出来了。块间双线性插值抹掉块缝。
        val base = clahe(stretched, width, height)

        // 6. 反锐化：透视变换是双线性采样，细笔画会被抹成两三像素宽的灰带，不补回来看着就是糊。
        //    只加边缘的过冲，不动平坦区域（阈值太低会把纸面噪点放大成麻点）。
        val blurred = boxMean(base, width, height, SHARPEN_WINDOW)
        val final = IntArray(size) { i ->
            val v = base[i]
            val edge = v - blurred[i]
            if (edge > SHARPEN_FLOOR || edge < -SHARPEN_FLOOR) {
                (v + edge * SHARPEN_GAIN_GRAY).roundToInt().coerceIn(0, 255)
            } else {
                v
            }
        }

        val result = IntArray(size) { (0xFF shl 24) or (final[it] shl 16) or (final[it] shl 8) or final[it] }
        return Bitmap.createBitmap(result, width, height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Sauvola 局部自适应阈值：逐像素按邻域均值和标准差算「暗到多少就算墨」。
     *
     * 邻域用可分离滑动窗口算，O(1)/像素；不引 OpenCV，纯 `Bitmap` 就能做。
     * 返回阈值本身（不是掩码），出图时要按「比阈值暗多少」摊灰度，光有掩码不够。
     */
    private fun thresholdOf(flat: IntArray, width: Int, height: Int): IntArray {
        val radius = sauvolaRadius(width, height)
        val window = radius * 2 + 1
        // 用整数滑动均值就够：截断误差不到 1 个灰阶，开方后对阈值的影响可以忽略。
        // 换成 FloatArray 要多占一倍内存（几千万像素的手机上就是几十 MB）。
        val mean = boxMean(flat, width, height, window)
        val square = IntArray(flat.size) { flat[it] * flat[it] }
        val meanSquare = boxMean(square, width, height, window)
        // 阈值直接写回 mean 那份数组：两张全图的 IntArray 在手机上就是三十多 MB，
        // 能省一份是一份（裁剪后每边 2400 的图，单份就 20 MB 上下）。
        for (i in flat.indices) {
            val m = mean[i].toFloat()
            // 方差 = E[x²] − E[x]²，标准差取其平方根
            val s = kotlin.math.sqrt((meanSquare[i] - m * m).coerceAtLeast(0f))
            mean[i] = (m * (1f + SAUVOLA_K * (s / 128f - 1f))).roundToInt().coerceIn(0, 255)
        }
        return mean
    }

    private fun inkOf(flat: IntArray, width: Int, height: Int): BooleanArray {
        val threshold = thresholdOf(flat, width, height)
        return BooleanArray(flat.size) { flat[it] < threshold[it] }
    }

    /**
     * 3×3 中值滤波：掐掉比周围暗、又只有一两个像素的细节。
     *
     * 证件纸印着防伪花纹，手机拍下来是一层灰麻点；二值化时这些麻点连成片，整页看着像蒙了脏灰。
     * 笔画至少三四个像素宽，3×3 窗口里中值取到的仍然是笔画本身，掐不掉；麻点周围只有一两个暗像素，
     * 中值直接把它们抹平。条码竖条实测也都在三像素以上，过这道不伤（离线同一张纸对比过）。
     *
     * 边界按 clamp 取值，省一份填充副本：左右上下各复制一格边缘，代价可以忽略。
     */
    private fun median3(src: IntArray, width: Int, height: Int): IntArray {
        val out = IntArray(src.size)
        val window = IntArray(9)
        for (y in 0 until height) {
            val up = if (y > 0) -width else 0
            val down = if (y + 1 < height) width else 0
            val row = y * width
            for (x in 0 until width) {
                val i = row + x
                val l = if (x > 0) -1 else 0
                val r = if (x + 1 < width) 1 else 0
                window[0] = src[i + up + l]
                window[1] = src[i + up]
                window[2] = src[i + up + r]
                window[3] = src[i + l]
                window[4] = src[i]
                window[5] = src[i + r]
                window[6] = src[i + down + l]
                window[7] = src[i + down]
                window[8] = src[i + down + r]
                // 九个数的中位：插入排序排到中间就够了，比整份排序便宜一半
                for (k in 1 until 9) {
                    val v = window[k]
                    var j = k - 1
                    while (j >= 0 && window[j] > v) {
                        window[j + 1] = window[j]
                        j--
                    }
                    window[j + 1] = v
                }
                out[i] = window[4]
            }
        }
        return out
    }

    /**
     * 3×3 的 `[1,2,1]` 分离模糊一轮（σ≈0.7）：把硬边摊成一像素的灰过渡。
     *
     * 出图的墨量是连续值，模糊它等于「给这条边做平滑」——用户说的「线条边缘毛躁」就是二值化
     * 留下的台阶，在连续场上糊一轮之后，边上不再一格一格地跳，字也没被糊掉。
     */
    private fun blur3(src: ByteArray, width: Int, height: Int): ByteArray {
        val mid = ByteArray(src.size)
        val out = ByteArray(src.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val c = src[row + x].toInt() and 0xFF
                val l = if (x > 0) src[row + x - 1].toInt() and 0xFF else c
                val r = if (x + 1 < width) src[row + x + 1].toInt() and 0xFF else c
                mid[row + x] = ((l + 2 * c + r) / 4).toByte()
            }
        }
        for (y in 0 until height) {
            val row = y * width
            val up = if (y > 0) row - width else row
            val down = if (y + 1 < height) row + width else row
            for (x in 0 until width) {
                val c = mid[row + x].toInt() and 0xFF
                val u = mid[up + x].toInt() and 0xFF
                val d = mid[down + x].toInt() and 0xFF
                out[row + x] = ((u + 2 * c + d) / 4).toByte()
            }
        }
        return out
    }

    /**
     * 把糊出来的半透明中间调往黑里压（`w' = 255·(w/255)^INK_SOLID_POWER`）。
     *
     * 为什么必须压：模糊只是把台阶换成灰过渡，过渡本身是「60% 覆盖率就画 60% 灰」，
     * 一根 2.83px 的笔画中心全是墨、两侧一两格却是 150~180 的灰——远看整页字像蒙了层灰纱。
     * 扫描全能王按 13.9% 的带墨量出图，看着就比我们实。压完笔画**宽度不变**（半高线定过界），
     * 只是把过渡里的灰收成黑：笔宽仍 2.83px、带墨 14.4%（扫描王 13.9%）。
     *
     * 用 256 项查找表：每像素只做一次数组取值，不加浮点运算。
     */
    private fun solidify(weight: ByteArray) {
        val table = solidTable
        for (i in weight.indices) weight[i] = table[weight[i].toInt() and 0xFF]
    }

    private val solidTable: ByteArray by lazy {
        ByteArray(256) { v ->
            (255.0 * Math.pow(v / 255.0, INK_SOLID_POWER.toDouble()) + 0.5).toInt().toByte()
        }
    }

    /**
     * 顶端行的拉直位移场：`off[x]` 是这一列在页面顶端要抬多少像素，`start` 往下线性收敛到 `end`。
     *
     * 只认「整行被搬动」：顶端那一行墨的上沿、下沿必须同向且基本平行。
     * 反向（一个字高一个字矮）是「这一列正好落在大小写/括号上」的量法假象，照它拉会把字拉变形——
     * 扫描王那版同一批正文行也都带 2~4% 的「上沿斜率」，那是字高差异，不是歪。
     */
    private class CurlField(val off: FloatArray, val start: Int, val end: Int) {
        /** 位移的绝对值上限（px）。 */
        fun peak(): Int {
            var p = 0f
            for (v in off) p = max(p, abs(v))
            return p.roundToInt()
        }
    }

    /** 页顶端那一条单行文字的倾斜量出来，做成只在页顶生效的竖直位移场；量不到返回 null。 */
    private fun curlField(ink: BooleanArray, width: Int, height: Int): CurlField? {
        val margin = max(2, (width * 0.04f).roundToInt())
        val tail = width - margin
        if (tail - margin < 64) return null

        // 顶端那一条「带」：从第一行有墨开始，往下到第一次整行断开的上一行。
        val count = IntArray(height)
        for (y in 0 until height) {
            val row = y * width
            var c = 0
            for (x in margin until tail) if (ink[row + x]) c++
            count[y] = c
        }
        var bandTop = -1
        for (y in 0 until height) if (count[y] >= 5) { bandTop = y; break }
        if (bandTop < 0) return null
        var bandBottom = bandTop
        while (bandBottom + 1 < height && count[bandBottom + 1] >= 5) bandBottom++
        val bandHeight = bandBottom - bandTop + 1
        // 太薄量不准；太高说明是好几行粘成一团或一整块墨（表格框、照片），上沿下沿不是同一条基线。
        if (bandHeight < 12 || bandHeight > height / 6) return null

        val capacity = tail - margin
        val xs = IntArray(capacity)
        val tops = FloatArray(capacity)
        val bots = FloatArray(capacity)
        val cents = FloatArray(capacity)
        var n = 0
        for (x in margin until tail) {
            var t = -1
            var b = -1
            var c = 0
            var sum = 0
            for (y in bandTop..bandBottom) {
                if (ink[y * width + x]) {
                    if (t < 0) t = y
                    b = y
                    c++
                    sum += y - bandTop
                }
            }
            if (c < 2) continue
            xs[n] = x
            tops[n] = (t - bandTop).toFloat()
            bots[n] = (b - bandTop).toFloat()
            cents[n] = sum.toFloat() / c
            n++
        }
        if (n < capacity / 5) return null

        val kt = fitLine(xs, tops, n)[0]
        val kb = fitLine(xs, bots, n)[0]
        if (kt * kb <= 0f) return null
        if (abs(kt - kb) > CURL_PARALLEL * max(abs(kt), abs(kb))) return null
        // 上沿下沿同向同幅 → 这一整行在照片里是「被搬动的」，倾角就是它自己的倾角。
        // 以前这里把倾角当「转正的残量」减掉了，只剩波浪，于是标题不管怎么拉都是斜的
        // （实测一行 1545px 抬升 45px，扫描王同一行 52px，两家都歪着——用户看到的就是这个）。
        val tilt = ((kt + kb) / 2f).coerceIn(-CURL_TILT_MAX, CURL_TILT_MAX)

        // 逐列重心按图宽 7% 平滑：一个字只占一两列，平滑后落下去的就是整行的形状。
        val present = BooleanArray(width)
        for (i in 0 until n) present[xs[i]] = true
        val preSum = DoubleArray(width + 1)
        val preCnt = IntArray(width + 1)
        for (i in 0 until n) {
            preSum[xs[i] + 1] = cents[i].toDouble()
            preCnt[xs[i] + 1] = 1
        }
        for (x in 0 until width) {
            preSum[x + 1] += preSum[x]
            preCnt[x + 1] += preCnt[x]
        }
        val half = max(4, (width * CURL_SMOOTH / 2f).roundToInt())
        val smooth = FloatArray(width)
        val smoothOk = BooleanArray(width)
        for (x in 0 until width) {
            val a = max(0, x - half)
            val b = min(width - 1, x + half)
            val c = preCnt[b + 1] - preCnt[a]
            if (c > 0) {
                smooth[x] = ((preSum[b + 1] - preSum[a]) / c).toFloat()
                smoothOk[x] = true
            }
        }

        // 去掉残余的整行倾斜（转正那一步的残量），再减均值：只把这一行拉平，不把整条线搬走
        // （搬走会挤掉上方的白边）。
        var m = 0
        for (x in 0 until width) if (present[x] && smoothOk[x]) m++
        if (m < capacity / 5) return null
        val px = IntArray(m)
        val py = FloatArray(m)
        var k = 0
        for (x in 0 until width) {
            if (present[x] && smoothOk[x]) {
                px[k] = x
                py[k] = smooth[x]
                k++
            }
        }
        val line = fitLine(px, py, m)
        var mean = 0f
        for (i in 0 until m) mean += smooth[px[i]] - (line[0] * px[i] + line[1])
        mean /= m

        // 拉平这一行：波浪（逐列重心去倾斜去均值）+ 这一行自己的倾角。倾角必须留着，
        // 否则「波浪」修得再好，整行还是斜的（见 [CURL_TILT_MAX]）。
        // 减均值只是不让整条行往上/往下搬（搬走会挤掉上方的白边）。
        val off = FloatArray(width)
        val halfWidth = width / 2f
        for (x in 0 until width) {
            if (smoothOk[x]) {
                off[x] = smooth[x] - (line[0] * x + line[1]) - mean + tilt * (x - halfWidth)
            }
        }
        // 滑窗盖不到的列（行首行尾外侧的空白）沿用最近的有效列，位移场不能在这里跳。
        var carry = Float.NaN
        for (x in 0 until width) {
            if (smoothOk[x]) carry = off[x] else if (!carry.isNaN()) off[x] = carry
        }
        carry = Float.NaN
        for (x in width - 1 downTo 0) {
            if (smoothOk[x]) carry = off[x] else if (!carry.isNaN()) off[x] = carry
        }
        var low = 0f
        var high = 0f
        for (v in off) {
            low = min(low, v)
            high = max(high, v)
        }
        if (high - low < CURL_MIN_PEAK || high - low > height * CURL_MAX_SHIFT * 2f) return null

        // 页顶块 = 首带 + 紧跟其后的「续行」（标题折到第二行那种：又窄、又挨得近）。
        // 整块一起转正：折下来的那行跟着转，两行之间的行距才不会被转歪。
        var blockBottom = bandBottom
        var probe = bandBottom + 1
        var merges = 0
        while (probe < height && merges < 3) {
            if (count[probe] < 5) {
                probe++
                continue
            }
            val nextStart = probe
            var nextEnd = nextStart
            while (nextEnd + 1 < height && count[nextEnd + 1] >= 5) nextEnd++
            if (nextStart - blockBottom > CURL_MERGE_GAP) break
            var left = width
            var right = -1
            for (y in nextStart..nextEnd) {
                val row = y * width
                for (x in margin until tail) {
                    if (ink[row + x]) {
                        if (x < left) left = x
                        if (x > right) right = x
                    }
                }
            }
            if (right - left > width * CURL_MERGE_WIDE) break
            blockBottom = nextEnd
            merges++
            probe = nextEnd + 1
        }

        // 收敛段落在页顶块与下一块之间的空白里：位移在空白中消化掉，下一行一个字都不动。
        // （早先一律收到页高 12% 处，结果紧跟在标题下面的那行吃到了半程位移，反倒被拉歪了。）
        var nextTop = height
        for (y in blockBottom + 1 until height) {
            if (count[y] >= 5) {
                nextTop = y
                break
            }
        }
        val end = max(
            blockBottom + 2,
            min(nextTop, blockBottom + (height * CURL_TAPER).roundToInt()),
        )
        return CurlField(off, blockBottom, end)
    }

    /**
     * 按 [curlField] 的位移场把整页竖直重采样，尺寸不变。
     *
     * 位移有正有负；负的那一侧要往上取像素，页顶只有十几像素余量，所以先在顶上补一段白纸、
     * 再从底部白纸裁掉同样高度（实测底部成片留白有 300px 以上，裁掉 45px 无影响）。
     */
    private fun unbendTop(
        work: IntArray,
        ink: BooleanArray,
        width: Int,
        height: Int,
    ): Pair<IntArray, BooleanArray>? {
        val field = curlField(ink, width, height)
        if (field == null) {
            Log.i("DocScan", "拉直 未启用（页顶量不到整行搬动）")
            return null
        }
        var lowest = 0f
        for (v in field.off) lowest = min(lowest, v)
        val pad = max(0, (-lowest).roundToInt() + 1)
        Log.i("DocScan", "拉直 顶端位移 ${(-lowest).roundToInt()}/${field.peak()}px 补白 ${pad}px 收敛到 y${field.end}")
        val tall = height + pad
        val paper = PAPER_LEVEL.roundToInt()
        val srcWork = IntArray(width * tall) { paper }
        val srcInk = BooleanArray(width * tall)
        work.copyInto(srcWork, pad * width)
        ink.copyInto(srcInk, pad * width)

        val outWork = IntArray(width * height) { paper }
        val outInk = BooleanArray(width * height)
        val rampSpan = max(1, field.end - field.start).toFloat()
        for (y in 0 until height) {
            // 收敛段：页顶整段照位移场搬，往下在 field.end 处归零，正文一列不动。
            val ramp = if (y <= field.start) 1f else ((field.end - y) / rampSpan).coerceIn(0f, 1f)
            val row = y * width
            for (x in 0 until width) {
                // 双线性取样：源行 = 目标行 + 位移。位移为正 = 从下方取 = 内容上移；
                // 位移为负的那一侧要取到页顶之外，落在补出来的白纸行上。
                val sy = (pad + y + field.off[x] * ramp).coerceIn(0f, (tall - 1).toFloat())
                val y0 = min(sy.toInt(), tall - 2)
                val ty = sy - y0
                val i0 = y0 * width + x
                val i1 = i0 + width
                outWork[row + x] = (srcWork[i0] * (1 - ty) + srcWork[i1] * ty).roundToInt().coerceIn(0, 255)
                val m = (if (srcInk[i0]) 1f else 0f) * (1 - ty) + (if (srcInk[i1]) 1f else 0f) * ty
                outInk[row + x] = m > 0.4f
            }
        }
        return outWork to outInk
    }

    /**
     * 左边拉成一列：整页内容被拍斜的那一点点剪切掉。
     *
     * 单应（四个角）只能把纸摆正，纸上的**字列**照样是斜的：实测这张纸每一行最左边的墨点
     * 一路从 102px 漂到 131px（1.6% 图宽），扫描王那份同 28px——两家都斜着，用户看到的是
     * 「每一行的左边都不齐，标题还戳在外面」。
     *
     * 做法：按行量最左边的墨点，分 [COLUMN_BLOCKS] 块各取 10% 分位（分位是为了躲开
     * 分数横线那种「一行只有中间一小段墨」的行），三点平滑，取全页中位当目标列，
     * 块间线性插值，逐行**整行横移**。整行刚性平移 = 不重采样，字不糊也不变形。
     *
     * 只在漂移「连续」时动手：块与块之间一旦出现台阶（居中的标题、缩进的段落），
     * 那不是拍照斜，是排版本身，一律不动。
     */
    private fun alignColumn(
        work: IntArray,
        ink: BooleanArray,
        width: Int,
        height: Int,
    ): Pair<IntArray, BooleanArray> {
        val rowMin = max(3, (width * 0.004f).roundToInt())
        val blockH = max(32, height / COLUMN_BLOCKS)
        val blocks = (height + blockH - 1) / blockH
        val rows = IntArray(height)
        for (y in 0 until height) {
            val row = y * width
            var c = 0
            for (x in 0 until width) if (ink[row + x]) c++
            rows[y] = c
        }

        // 每块一根「左边」：块内逐行最左墨点的 10% 分位。
        val hist = IntArray(width)
        val vals = IntArray(blocks) { -1 }
        for (b in 0 until blocks) {
            java.util.Arrays.fill(hist, 0)
            val y0 = b * blockH
            val y1 = min(height, y0 + blockH)
            var n = 0
            for (y in y0 until y1) {
                if (rows[y] < rowMin) continue
                val row = y * width
                var x = 0
                while (x < width && !ink[row + x]) x++
                if (x >= width) continue
                hist[x]++
                n++
            }
            if (n < 8) continue
            var acc = 0
            val want = max(1, (n * 0.10f).roundToInt())
            for (x in 0 until width) {
                acc += hist[x]
                if (acc >= want) {
                    vals[b] = x
                    break
                }
            }
        }

        // 三点平滑（把单个块里的字形差异摊掉）
        val smoothed = IntArray(blocks) { -1 }
        for (b in 0 until blocks) {
            if (vals[b] < 0) continue
            var sum = 0
            var cnt = 0
            for (d in -1..1) {
                val i = b + d
                if (i in 0 until blocks && vals[i] >= 0) {
                    val w = if (d == 0) 2 else 1
                    sum += vals[i] * w
                    cnt += w
                }
            }
            smoothed[b] = (sum.toFloat() / cnt).roundToInt()
        }

        // 台阶判据：相邻两块跳太多 = 排版（居中/缩进），不是拍斜。
        val stepMax = max(4, (width * COLUMN_MAX_STEP).roundToInt())
        var prev = -1
        var low = width
        var high = -1
        var count = 0
        for (b in 0 until blocks) {
            val v = smoothed[b]
            if (v < 0) continue
            if (prev >= 0 && abs(v - prev) > stepMax) {
                Log.i("DocScan", "左边 不剪切（第 $b 块跳 ${v - prev}px，像排版不像拍斜）")
                return work to ink
            }
            low = min(low, v)
            high = max(high, v)
            count++
            prev = v
        }
        if (count < 4 || high - low < COLUMN_MIN_SPREAD) return work to ink

        // 目标列 = 各块的中位
        val tmp = IntArray(count)
        var k = 0
        for (b in 0 until blocks) if (smoothed[b] >= 0) tmp[k++] = smoothed[b]
        java.util.Arrays.sort(tmp, 0, count)
        val target = tmp[count / 2]

        // 每块要横移多少：把这一块的左边搬到目标列。正数 = 往右搬。
        val maxShift = (width * COLUMN_MAX_SHIFT).roundToInt()
        val shift = IntArray(height)
        var prevB = -1
        var prevD = 0
        for (b in 0 until blocks) {
            if (smoothed[b] < 0) continue
            val d = target - smoothed[b]
            val yc = b * blockH + blockH / 2
            if (prevB < 0) {
                // 第一块之前（页顶那块量不到时）直接沿用第一块的位移，别留台阶。
                for (y in 0..min(height - 1, yc)) shift[y] = d
            } else {
                val y0 = prevB * blockH + blockH / 2
                for (y in y0 until min(height, yc)) {
                    val t = (y - y0).toFloat() / max(1, yc - y0)
                    shift[y] = (prevD * (1 - t) + d * t).roundToInt()
                }
            }
            prevB = b
            prevD = d
        }
        if (prevB >= 0) {
            val y0 = prevB * blockH + blockH / 2
            for (y in y0 until height) shift[y] = prevD
        }

        val paper = PAPER_LEVEL.roundToInt()
        val outWork = IntArray(width * height)
        val outInk = BooleanArray(width * height)
        var most = 0
        for (y in 0 until height) {
            val sh = shift[y].coerceIn(-maxShift, maxShift)
            if (abs(sh) > most) most = abs(sh)
            val row = y * width
            if (sh == 0) {
                work.copyInto(outWork, row, row, row + width)
                ink.copyInto(outInk, row, row, row + width)
                continue
            }
            java.util.Arrays.fill(outWork, row, row + width, paper)
            if (sh > 0) {
                work.copyInto(outWork, row + sh, row, row + width - sh)
                ink.copyInto(outInk, row + sh, row, row + width - sh)
            } else {
                work.copyInto(outWork, row, row - sh, row + width)
                ink.copyInto(outInk, row, row - sh, row + width)
            }
        }
        Log.i("DocScan", "左边 剪切 ${high - low}px → 目标列 ${target}px（最大平移 ${most}px）")
        return outWork to outInk
    }

    /**
     * 两级去畸变场（[LEVEL_FIELD2] 打开时走这里，见 [levelLines] 的入口）。
     *
     * 场模型是**二维**的：`D(x, y) = B(y)·u + C(y)·u²`，`u = (x − cx)/cx ∈ [−1, 1]`。
     * B 是「左右差的一半」——一行被转了一个角；C 是「下垂」——一行被压成弧。
     * 上一版只有 B 那一项（`v = −q·(x−cx)`），抛物线项压根不存在，所以页底那种
     * 「中间高、右边低」的弯怎么转都转不平：用户说的「下半部分水平线向下凹」就是缺这一项。
     *
     * 两级：
     * 1. 粗场：B(y)、C(y) 各用 [FIELD2_K] 个高斯基展开，坐标下降让整页行投影最尖，
     *    再乘一项曲率惩罚（[FIELD2_LAM]）。不罚的话优化会为了多榨一点尖锐度
     *    把相邻两带拉成反方向——那等于纵向把字压扁（K=20 实测系数 −10.8 → +55.8 → −18.0）。
     * 2. 局部片：每片（高 [FIELD2_SLAB] 个行距）只由自己那几行打分，从当前场出发小幅修正，
     *    片间汉宁窗叠加。全局拟合里标题和第一题被同一个带牵制、只能折中；分片后标题
     *    才能单独摆平（判决台实测标题残余 −13.3px → +3.5px）。
     *
     * 打分统一在「按 x 分箱的墨量」上做：一次打分只剩 height×bins 次加法，手机上才跑得动。
     * 不这么降维，整页逐列打分在真机上是三秒以上。
     */
    private fun levelField(
        work: IntArray,
        ink: BooleanArray,
        width: Int,
        height: Int,
        top: List<Int>,
        bottom: List<Int>,
    ): Pair<IntArray, BooleanArray> {
        val tag = "二维场"
        val t0 = System.currentTimeMillis()
        val cx = width / 2f
        val paper = PAPER_LEVEL.roundToInt()

        // —— 拟合范围：只取「真文字」那几带的上下界 ——
        val hMin = max(6, (height * 0.0035f).roundToInt())
        val hMax = max(hMin + 4, (height * 0.042f).roundToInt())
        var yLo = height
        var yHi = -1
        for (i in top.indices) {
            val h = bottom[i] - top[i] + 1
            if (h < hMin || h > hMax) continue
            if (top[i] < yLo) yLo = top[i]
            if (bottom[i] > yHi) yHi = bottom[i]
        }
        if (yHi - yLo < height * 0.05f) {
            yLo = top[0]
            yHi = bottom[bottom.size - 1]
        }
        if (yHi - yLo < height * 0.05f) {
            Log.i("DocScan", "$tag 未启用（文字高度 ${yHi - yLo}px）")
            return work to ink
        }

        // —— 分箱墨量：cell[y, bin] ——
        val bins = FIELD2_BINS
        val step = FIELD2_ROW_STEP
        val binOf = IntArray(width) { (it * bins / width).coerceIn(0, bins - 1) }
        val cell = IntArray(height * bins)
        var m0 = 0.0
        for (y in 0 until height) {
            val row = y * width
            val off = y * bins
            var c = 0
            for (x in 0 until width) {
                if (ink[row + x]) {
                    cell[off + binOf[x]]++
                    c++
                }
            }
            if (y % step == 0) m0 += c.toDouble()
        }
        if (m0 < 1.0) return work to ink
        val ub = DoubleArray(bins) { ((it + 0.5) * width / bins - cx) / cx }
        val ub2 = DoubleArray(bins) { ub[it] * ub[it] }
        val dMax = FIELD2_DMAX.toDouble()

        // —— 高斯基（行方向）：基宽 = 0.60 × 带距，按行归一化 ——
        val k = FIELD2_K
        val spacing = (yHi - yLo).toDouble() / k
        val sig = max(spacing * 0.60, 1.0)
        val phi = DoubleArray(height * k)
        for (g in 0 until k) {
            val center = yLo + (g + 0.5) * spacing
            val inv = 1.0 / (2.0 * sig * sig)
            for (y in 0 until height) {
                val yy = y.coerceIn(yLo, yHi).toDouble()
                val d = yy - center
                phi[y * k + g] = exp(-d * d * inv)
            }
        }
        for (y in 0 until height) {
            val off = y * k
            var s = 0.0
            for (g in 0 until k) s += phi[off + g]
            if (s > 1e-12) for (g in 0 until k) phi[off + g] /= s
        }

        val bv = DoubleArray(height)
        val cv = DoubleArray(height)
        val coef = DoubleArray(2 * k)

        /** 改一个系数并把场增量更新（不重算整条 y）。 */
        fun bump(index: Int, delta: Double) {
            if (delta == 0.0) return
            val g = index / 2
            if (index % 2 == 0) {
                for (y in 0 until height) bv[y] += delta * phi[y * k + g]
            } else {
                for (y in 0 until height) cv[y] += delta * phi[y * k + g]
            }
            coef[index] += delta
        }

        val prof = IntArray(height)

        /** 整页打分：采样行 = y + D，D 逐箱算；一行字被摆平时投影最尖。 */
        fun sharp(page: IntArray): Double {
            java.util.Arrays.fill(prof, 0)
            var y = 0
            while (y < height) {
                val b = bv[y]
                val c = cv[y]
                for (j in 0 until bins) {
                    var d = b * ub[j] + c * ub2[j]
                    if (d > dMax) d = dMax else if (d < -dMax) d = -dMax
                    var i = y + Math.round(d).toInt()
                    if (i < 0) i = 0 else if (i >= height) i = height - 1
                    val v = page[i * bins + j]
                    if (v != 0) prof[y] += v
                }
                y += step
            }
            var sum = 0L
            var sq = 0.0
            for (y in 0 until height) {
                val p = prof[y]
                if (p != 0) {
                    sum += p
                    sq += p.toDouble() * p
                }
            }
            // 掩膜总数守卫：位移把太多墨点推出页外时，这一组系数不可信。
            if (sum < 0.85 * m0) return -1.0
            return sq / (sum.toDouble() * sum)
        }

        /** 相邻带之间的二阶差 —— 纸是连续曲面，系数序列不该抖。 */
        fun curvature(): Double {
            var s = 0.0
            for (off in 0..1) {
                for (g in 2 until k) {
                    val dd = coef[2 * g + off] - 2 * coef[2 * (g - 1) + off] + coef[2 * (g - 2) + off]
                    s += dd * dd
                }
            }
            return if (k < 3) 0.0 else s / (2.0 * (k - 2)) / (spacing * spacing)
        }

        fun objective(): Double = sharp(cell) * (1.0 - FIELD2_LAM * curvature())

        // —— 粗场：坐标下降 ——
        var best = objective()
        var evals = 0
        var pass = 0
        while (pass < 5) {
            val before = best
            for (i in 0 until 2 * k) {
                val lim = if (i % 2 == 0) dMax else dMax * 0.7
                var span = lim
                repeat(pass) { span /= 1.7 }
                val old = coef[i]
                var pick = old
                var val0 = best
                for (gl in FIELD2_GRID) {
                    val nv = old + gl * span / 8.0
                    if (nv == old || abs(nv) > lim) continue
                    bump(i, nv - coef[i])
                    val s = objective()
                    evals++
                    if (s > val0) {
                        val0 = s
                        pick = nv
                    }
                }
                bump(i, pick - coef[i])
                best = val0
            }
            pass++
            // 整趟都没有改进才停：单看某个系数没动就停，会漏掉后面几条带
            if (best <= before * (1.0 + 1e-9)) break
        }

        // —— 把粗场作用到分箱掩膜上，局部片在这张「已经大致摆平」的掩膜上找残差 ——
        val fixed = IntArray(height * bins)
        for (y in 0 until height) {
            val b = bv[y]
            val c = cv[y]
            val off = y * bins
            for (j in 0 until bins) {
                val v = cell[off + j]
                if (v == 0) continue
                var d = b * ub[j] + c * ub2[j]
                if (d > dMax) d = dMax else if (d < -dMax) d = -dMax
                var i = y + Math.round(d).toInt()
                if (i < 0) i = 0 else if (i >= height) i = height - 1
                fixed[i * bins + j] += v
            }
        }

        var pitch = 0
        run {
            val gaps = IntArray(top.size) { 0 }
            var gN = 0
            for (i in 1 until top.size) {
                val gap = top[i] - top[i - 1]
                if (gap > 3) gaps[gN++] = gap
            }
            if (gN > 0) {
                java.util.Arrays.sort(gaps, 0, gN)
                pitch = gaps[gN / 2]
            } else {
                val hs = IntArray(top.size) { bottom[it] - top[it] + 1 }
                java.util.Arrays.sort(hs)
                pitch = (hs[hs.size / 2] * 1.6f).roundToInt()
            }
        }
        if (pitch < 8) pitch = 8

        val slabH = max(24, (pitch * FIELD2_SLAB).roundToInt())
        val stride = max(8, (pitch * FIELD2_STRIDE).roundToInt())
        val win = DoubleArray(slabH + 1)
        for (i in win.indices) {
            win[i] = if (slabH == 0) 1.0 else 0.5 - 0.5 * cos(2.0 * Math.PI * i / slabH)
        }
        val accB = DoubleArray(height)
        val accC = DoubleArray(height)
        val accW = DoubleArray(height)
        val cap = FIELD2_CAP.toDouble()
        val lp = IntArray(slabH + 1)

        var patches = 0
        var slab = -slabH / 3
        while (slab < height) {
            val a0 = max(0, slab)
            val a1 = min(height, slab + slabH)
            var m = 0.0
            var mS = 0.0
            for (y in a0 until a1) {
                val off = y * bins
                var c = 0
                for (j in 0 until bins) c += fixed[off + j]
                m += c
                if (y % step == 0) mS += c
            }
            if (a1 - a0 >= (slabH * 0.5f).roundToInt() && m >= 0.004 * (a1 - a0) * bins) {
                val rows = a1 - a0

                fun localSharp(lb: Double, lc: Double): Double {
                    java.util.Arrays.fill(lp, 0, rows, 0)
                    var y = a0
                    while (y < a1) {
                        val off = y * bins
                        for (j in 0 until bins) {
                            var d = lb * ub[j] + lc * ub2[j]
                            if (d > cap) d = cap else if (d < -cap) d = -cap
                            var i = y + Math.round(d).toInt()
                            if (i < a0) i = a0 else if (i >= a1) i = a1 - 1
                            val v = fixed[i * bins + j]
                            if (v != 0) lp[y - a0] += v
                        }
                        y += step
                    }
                    var sum = 0L
                    var sq = 0.0
                    for (r in 0 until rows) {
                        val p = lp[r]
                        if (p != 0) {
                            sum += p
                            sq += p.toDouble() * p
                        }
                    }
                    if (sum < 0.85 * mS) return -1.0
                    return sq / (sum.toDouble() * sum)
                }

                var lb = 0.0
                var lc = 0.0
                var lBest = localSharp(0.0, 0.0)
                var lp2 = 0
                while (lp2 < 3) {
                    var span = 8.0
                    repeat(lp2) { span /= 1.8 }
                    for (which in 0..1) {
                        val old = if (which == 0) lb else lc
                        val lim = if (which == 0) cap else cap * 0.8
                        var pick = old
                        var val0 = lBest
                        for (gl in FIELD2_GRID) {
                            val nv = old + gl * span / 8.0
                            if (nv == old || abs(nv) > lim) continue
                            val s = if (which == 0) localSharp(nv, lc) else localSharp(lb, nv)
                            if (s > val0) {
                                val0 = s
                                pick = nv
                            }
                        }
                        if (which == 0) lb = pick else lc = pick
                        lBest = val0
                    }
                    lp2++
                }
                for (y in a0 until a1) {
                    val w = win[y - slab]
                    accB[y] += w * lb
                    accC[y] += w * lc
                    accW[y] += w
                }
                patches++
            }
            slab += stride
        }

        for (y in 0 until height) {
            val w = accW[y]
            if (w > 1e-6) {
                bv[y] += accB[y] / w
                cv[y] += accC[y] / w
            }
        }

        // —— 纵向比例保险：左右两条边的位移在相邻行之间不许跳 ——
        //
        // 打分只认「行投影更尖」，而把一段字在纵向上压扁同样能让投影变尖（墨挤进更少的行，
        // 平方和按压缩倍数涨），所以最优解会拿压缩换分数：粗场是零曲率的直线斜坡、局部片
        // 各自独立选 lb/lc，相邻两片一片往上、一片往下一接，位移沿 y 的变化率就能到 1px/行
        // 以上——那已经是折叠：跳过的源行变一条白缝，重复采样的源行就是被压扁的字带
        // （2026-11-24 第 7 题那种「字矮一截、中间一道白缝」）。真实纸弯在相邻两行之间的
        // 位移差不到几分之一像素，这里给左右边缘的位移场都封一个斜率上限，超出的按
        // 「最小改动」摊到整段（前向后向求上下包络再取中点），既不许压扁也不留折角。
        var rampBefore = 0.0
        var rampAfter = 0.0
        run {
            val left = DoubleArray(height) { bv[it] - cv[it] }
            val right = DoubleArray(height) { bv[it] + cv[it] }
            for (y in 1 until height) {
                rampBefore = max(rampBefore, abs(left[y] - left[y - 1]))
                rampBefore = max(rampBefore, abs(right[y] - right[y - 1]))
            }
            limitRamp(left, FIELD2_RAMP)
            limitRamp(right, FIELD2_RAMP)
            for (y in 0 until height) {
                bv[y] = 0.5 * (left[y] + right[y])
                cv[y] = 0.5 * (right[y] - left[y])
            }
            for (y in 1 until height) {
                rampAfter = max(rampAfter, abs(left[y] - left[y - 1]))
                rampAfter = max(rampAfter, abs(right[y] - right[y - 1]))
            }
        }

        // —— 位移极值（u 上的抛物线段，极值在端点或顶点）——
        var vMin = 0.0
        var vMax = 0.0
        for (y in 0 until height) {
            val b = bv[y]
            val c = cv[y]
            var e0 = -b + c
            var e1 = b + c
            if (abs(c) > 1e-9) {
                val uv = -b / (2 * c)
                if (uv > -1.0 && uv < 1.0) {
                    val ev = b * uv + c * uv * uv
                    if (ev < e0) e0 = ev
                    if (ev > e1) e1 = ev
                }
            }
            if (e0 < vMin) vMin = e0
            if (e1 > vMax) vMax = e1
        }
        val most = max(abs(vMin), abs(vMax))
        if (most < 2.0) {
            DocDiag.text = "lev2_none_${most.roundToInt()}"
            Log.i("DocScan", "$tag 未启用（最大位移 ${most.roundToInt()}px）")
            return work to ink
        }

        // —— 一次双线性重采样：out[y] = in[y + D] ——
        val dOut = dMax + cap
        val padTop = max(0, (-vMin).roundToInt() + 1)
        val padBottom = max(0, vMax.roundToInt() + 1)
        val tall = height + padTop + padBottom
        val srcWork = IntArray(width * tall) { paper }
        val srcInk = BooleanArray(width * tall)
        work.copyInto(srcWork, padTop * width)
        ink.copyInto(srcInk, padTop * width)
        val outWork = IntArray(width * height) { paper }
        val outInk = BooleanArray(width * height)
        val limit = (tall - 1).toDouble()
        val xs = DoubleArray(width) { ((it - cx) / cx).toDouble() }
        for (y in 0 until height) {
            val b = bv[y]
            val c = cv[y]
            val row = y * width
            for (x in 0 until width) {
                val u = xs[x]
                var d = b * u + c * u * u
                if (d > dOut) d = dOut else if (d < -dOut) d = -dOut
                val sy = (padTop + y + d).coerceIn(0.0, limit)
                val y0 = min(sy.toInt(), tall - 2)
                val ty = (sy - y0).toFloat()
                val i0 = y0 * width + x
                val i1 = i0 + width
                outWork[row + x] =
                    (srcWork[i0] * (1 - ty) + srcWork[i1] * ty).roundToInt().coerceIn(0, 255)
                val mm = (if (srcInk[i0]) 1f else 0f) * (1 - ty) + (if (srcInk[i1]) 1f else 0f) * ty
                outInk[row + x] = mm > 0.4f
            }
        }
        DocDiag.text = "lev2_k${k}_p${patches}_v${most.roundToInt()}"
        if (rampBefore > FIELD2_RAMP * 1.01) {
            Log.i(
                "DocScan",
                "$tag 纵向斜率封顶 ${(rampBefore * 100).roundToInt() / 100.0}" +
                    " → ${(rampAfter * 100).roundToInt() / 100.0} px/行",
            )
        }
        Log.i(
            "DocScan",
            "$tag K=$k 范围 y$yLo-$yHi 带距 ${pitch}px 局部片 $patches 个 " +
                "最大位移 ${most.roundToInt()}px 采样 ${evals} 次 " +
                "耗时 ${System.currentTimeMillis() - t0}ms",
        )
        return outWork to outInk
    }

    /**
     * 把序列的逐行差压到 ±[rate] 以内，取最小改动：小于目标的最大 [rate]-Lipschitz 下包络
     * 与大于目标的最小上包络取中点。两者的平均仍是 [rate]-Lipschitz，所以输出不会折叠。
     */
    private fun limitRamp(v: DoubleArray, rate: Double) {
        val n = v.size
        if (n < 2) return
        val lo = DoubleArray(n)
        val hi = DoubleArray(n)
        lo[0] = v[0]
        hi[0] = v[0]
        for (i in 1 until n) {
            lo[i] = min(v[i], lo[i - 1] + rate)
            hi[i] = max(v[i], hi[i - 1] - rate)
        }
        for (i in n - 2 downTo 0) {
            lo[i] = min(lo[i], lo[i + 1] + rate)
            hi[i] = max(hi[i], hi[i + 1] - rate)
        }
        for (i in 0 until n) v[i] = 0.5 * (lo[i] + hi[i])
    }

    /**
     * 逐行转平：先量出整页的倾角场 q(y)，再按 `v(x, y) = −q(y)·(x − cx)` 逐行重采样。
     *
     * 量法：行带按候选斜率剪切，一行字落回同一段行时行投影最尖，用投影方差衡量
     * （与字形、公式、上下标无关）。带与带之间不能直接换值——纸是连续曲面，q 一跳
     * 整幅就出一条台阶，台阶高随 |x − cx| 线性放大（右边最重）。所以每条带的倾角
     * 带一个可靠度（投影峰锐度），沿 y 做局部一次拟合得到连续的 q(y)。
     * 返回原数组表示「没动」。
     */
    private fun levelLines(
        work: IntArray,
        ink: BooleanArray,
        width: Int,
        height: Int,
    ): Pair<IntArray, BooleanArray> {
        val tag = "转平"
        val rowMin = max(3, (width * 0.004f).roundToInt())
        val rowInk = IntArray(height)
        for (y in 0 until height) {
            val row = y * width
            var c = 0
            for (x in 0 until width) if (ink[row + x]) c++
            rowInk[y] = c
        }

        // 行带：与链路其它步骤同一口径（墨量 ≥ rowMin 的行连成带，间隔 6px 内合并）。
        val top = ArrayList<Int>()
        val bottom = ArrayList<Int>()
        fun pushBand(from: Int, to: Int) {
            if (bottom.isNotEmpty() && from <= bottom[bottom.size - 1] + 6) {
                bottom[bottom.size - 1] = to
            } else {
                top.add(from)
                bottom.add(to)
            }
        }
        var start = -1
        var last = 0
        for (y in 0 until height) {
            if (rowInk[y] >= rowMin) {
                if (start < 0) start = y
                last = y
            } else if (start >= 0) {
                pushBand(start, last)
                start = -1
            }
        }
        if (start >= 0) pushBand(start, last)

        // 拆行：一带里混进两行时，量出来的是两行的平均值（实测把 -25‰ 的一行量成 -34‰）。
        // 只认真空白谷，切点落在谷中间；切出来的块短于行高中位 [LEVEL_MIN_PIECE] 倍就不用。
        if (top.size >= 2) {
            val heights = IntArray(top.size) { bottom[it] - top[it] + 1 }
            val sorted = heights.copyOf()
            java.util.Arrays.sort(sorted)
            val medHeight = sorted[sorted.size / 2]
            val pieceTop = ArrayList<Int>()
            val pieceBottom = ArrayList<Int>()
            for (i in top.indices) {
                val y0 = top[i]
                val y1 = bottom[i]
                var peak = 0
                for (y in y0..y1) if (rowInk[y] > peak) peak = rowInk[y]
                val limit = peak * LEVEL_VALLEY_REL
                var from = y0
                var run = 0
                for (y in y0..y1 + 1) {
                    val low = y <= y1 && rowInk[y] < limit
                    if (low) {
                        run++
                        continue
                    }
                    if (run >= LEVEL_VALLEY_ROWS) {
                        val cut = y - run / 2
                        if (cut - from >= medHeight * LEVEL_MIN_PIECE &&
                            y1 - cut >= medHeight * LEVEL_MIN_PIECE
                        ) {
                            pieceTop.add(from)
                            pieceBottom.add(cut)
                            from = cut + 1
                        }
                    }
                    run = 0
                }
                pieceTop.add(from)
                pieceBottom.add(y1)
            }
            top.clear()
            top.addAll(pieceTop)
            bottom.clear()
            bottom.addAll(pieceBottom)
        }

        if (top.size < 3) {
            Log.i("DocScan", "$tag 未启用（行带 ${top.size} 条）")
            return work to ink
        }

        // 两级二维场（含抛物线项）。关掉开关就走下面上一版「逐带量倾角」。
        if (LEVEL_FIELD2) return levelField(work, ink, width, height, top, bottom)

        val cx = width / 2f
        val shiftMax = ((LEVEL_STEP * LEVEL_STEPS) * width / 2f).roundToInt() + 6
        var bandMax = 0
        for (i in top.indices) bandMax = max(bandMax, bottom[i] - top[i] + 1)
        val prof = IntArray(bandMax + 2 * shiftMax + 4)
        val profSize = prof.size

        /** 按斜率 q 剪切这一带后的行投影方差；一行字剪平时投影最尖。 */
        fun scoreAt(q: Float, y0: Int, y1: Int, x0: Int, x1: Int): Double {
            java.util.Arrays.fill(prof, 0)
            val mid = (x0 + x1) * 0.5f
            for (x in x0..x1) {
                val sh = (q * (x - mid)).roundToInt()
                for (y in y0..y1) {
                    if (ink[y * width + x]) prof[(y - sh) - y0 + shiftMax]++
                }
            }
            var sum = 0L
            var sq = 0.0
            for (i in 0 until profSize) {
                val v = prof[i]
                if (v != 0) {
                    sum += v
                    sq += v.toDouble() * v
                }
            }
            return sq - sum.toDouble() * sum / profSize
        }

        val coarse = FloatArray(2 * LEVEL_STEPS + 1) { (it - LEVEL_STEPS) * LEVEL_STEP }
        val scores = DoubleArray(coarse.size)
        val sampY = ArrayList<Int>()
        val sampTop = ArrayList<Int>()
        val sampBottom = ArrayList<Int>()
        val sampQ = ArrayList<Double>()
        val sampPeak = ArrayList<Double>()   // 投影峰锐度：局部拟合时当可靠度权重
        for (i in top.indices) {
            val y0 = top[i]
            val y1 = bottom[i]
            var x0 = width
            var x1 = -1
            for (x in 0 until width) {
                var any = false
                for (y in y0..y1) if (ink[y * width + x]) {
                    any = true
                    break
                }
                if (any) {
                    if (x < x0) x0 = x
                    x1 = x
                }
            }
            if (x0 > x1 || x1 - x0 + 1 < width * LEVEL_W_MIN) continue

            var total = 0.0
            for (c in coarse.indices) {
                scores[c] = scoreAt(coarse[c], y0, y1, x0, x1)
                total += scores[c]
            }
            var best = 0
            for (c in coarse.indices) if (scores[c] > scores[best]) best = c
            val mean = total / coarse.size
            val peak = if (mean > 0.0) scores[best] / mean else 0.0
            if (peak < LEVEL_PEAK_MIN) continue

            // 峰值处抛物线插值到亚像素，再在附近细搜一档。
            var q = coarse[best].toDouble()
            if (best in 1 until coarse.size - 1) {
                val a = scores[best - 1]
                val b = scores[best]
                val c = scores[best + 1]
                val den = a - 2 * b + c
                if (abs(den) > 1e-12) q += 0.5 * (a - c) / den * LEVEL_STEP
            }
            var fineQ = q
            var fineScore = scoreAt(q.toFloat(), y0, y1, x0, x1)
            for (d in -LEVEL_FINE_STEPS..LEVEL_FINE_STEPS) {
                if (d == 0) continue
                val qq = q + d * LEVEL_FINE_STEP
                val sc = scoreAt(qq.toFloat(), y0, y1, x0, x1)
                if (sc > fineScore) {
                    fineScore = sc
                    fineQ = qq
                }
            }
            sampY.add((y0 + y1) / 2)
            sampTop.add(y0)
            sampBottom.add(y1)
            sampQ.add(fineQ)
            sampPeak.add(peak)
            Log.i(
                "DocScan",
                "$tag 行 y$y0-$y1 倾角 ${(fineQ * 1000).roundToInt()}‰ 锐度 " +
                    ((peak * 10).roundToInt() / 10f),
            )
        }

        // 同一行被浅谷劈成两块、两块倾角又几乎一样 → 合回一条，避免行中间换倾角。
        if (sampQ.size >= 2) {
            val my = ArrayList<Int>()
            val mt = ArrayList<Int>()
            val mb = ArrayList<Int>()
            val mq = ArrayList<Double>()
            val mp = ArrayList<Double>()
            for (i in sampQ.indices) {
                val last = mq.size - 1
                if (last >= 0 &&
                    abs(sampQ[i] - mq[last]) <= LEVEL_MERGE_Q &&
                    sampTop[i] - mb[last] <= 8
                ) {
                    // 合回按行高加权：公式行矮、正文行高，等权平均会被矮块拽偏。
                    val hA = mb[last] - mt[last] + 1
                    val hB = sampBottom[i] - sampTop[i] + 1
                    mq[last] = (mq[last] * hA + sampQ[i] * hB) / (hA + hB)
                    mb[last] = sampBottom[i]
                    my[last] = (mt[last] + mb[last]) / 2
                    mp[last] = max(mp[last], sampPeak[i])
                } else {
                    my.add(sampY[i])
                    mt.add(sampTop[i])
                    mb.add(sampBottom[i])
                    mq.add(sampQ[i])
                    mp.add(sampPeak[i])
                }
            }
            sampY.clear()
            sampY.addAll(my)
            sampTop.clear()
            sampTop.addAll(mt)
            sampBottom.clear()
            sampBottom.addAll(mb)
            sampQ.clear()
            sampQ.addAll(mq)
            sampPeak.clear()
            sampPeak.addAll(mp)
        }

        if (sampY.size < 3) {
            DocDiag.text = "lev_skip_rows${sampY.size}"
            Log.i("DocScan", "$tag 未启用（可信行 ${sampY.size} 条）")
            return work to ink
        }

        // —— 连续 q(y)：先量场，再反演 ——
        // 逐带常量 q 在数学上必然在带间留台阶：v = q(y)·(x−cx)，q 一跳 v 就整幅跳，
        // 台阶高度随 |x−cx| 线性放大——这才是「前三题还行、越往下越挤、右边最重」。
        // 纸是连续曲面，所以 q(y) 必须连续：按投影峰锐度加权的局部一次拟合（tricube 核）
        // + 两遍 Huber 重加权。带宽取页高 9%——判决台（已知真值）上逐带残余 6.15‰、
        // 连续场 2.40‰，带宽 0.06/0.12/0.20 分别是 9.81/2.43/2.71‰。
        val qMax = LEVEL_TILT_MAX.toDouble()
        val n = sampQ.size
        val bandY = DoubleArray(n) { (sampTop[it] + sampBottom[it]) / 2.0 }
        val bandQ = DoubleArray(n) { sampQ[it] }
        val bandRel = DoubleArray(n) { max(0.05, sampPeak[it] - 1.25) }
        val bw = LEVEL_FIT_BW * height
        val halfW = width / 2.0
        val weights = bandRel.copyOf()

        fun localFit(w: DoubleArray): DoubleArray {
            val fit = DoubleArray(height)
            for (y in 0 until height) {
                var s0 = 0.0
                var s1 = 0.0
                var s2 = 0.0
                var t0 = 0.0
                var t1 = 0.0
                var bestI = 0
                var bestD = Double.MAX_VALUE
                for (i in 0 until n) {
                    val dy = bandY[i] - y
                    val ad = abs(dy)
                    if (ad < bestD) {
                        bestD = ad
                        bestI = i
                    }
                    val r = ad / bw
                    if (r >= 1.0) continue
                    val tri = 1.0 - r * r * r
                    val u = tri * tri * tri * w[i]
                    s0 += u
                    s1 += u * dy
                    s2 += u * dy * dy
                    t0 += u * bandQ[i]
                    t1 += u * bandQ[i] * dy
                }
                val det = s0 * s2 - s1 * s1
                fit[y] = when {
                    s0 <= 1e-9 -> bandQ[bestI]
                    abs(det) < 1e-12 -> t0 / s0
                    else -> (t0 * s2 - t1 * s1) / det
                }
            }
            return fit
        }

        var smooth = localFit(weights)
        repeat(2) {
            val r = DoubleArray(n)
            for (i in 0 until n) {
                r[i] = bandQ[i] - smooth[bandY[i].toInt().coerceIn(0, height - 1)]
            }
            val sortedR = r.copyOf()
            java.util.Arrays.sort(sortedR)
            val med = sortedR[n / 2]
            val dev = DoubleArray(n) { abs(r[it] - med) }
            java.util.Arrays.sort(dev)
            val sc = 1.4826 * dev[n / 2] + 1e-9
            for (i in 0 until n) {
                weights[i] = bandRel[i] * (1.5 * sc / max(abs(r[i]), 1e-9)).coerceIn(0.0, 1.0)
            }
            smooth = localFit(weights)
        }

        // 连续性保险：|dq/dy| 上限（超过说明拟合里还留着台阶），前后向扫描。
        val dqMax = LEVEL_FIELD_RATE / halfW
        for (pass in 0 until 8) {
            for (y in 1 until height) {
                val d = smooth[y] - smooth[y - 1]
                if (abs(d) > dqMax) smooth[y] = smooth[y - 1] + if (d > 0) dqMax else -dqMax
            }
            for (y in height - 2 downTo 0) {
                val d = smooth[y] - smooth[y + 1]
                if (abs(d) > dqMax) smooth[y] = smooth[y + 1] + if (d > 0) dqMax else -dqMax
            }
        }
        for (y in 0 until height) smooth[y] = smooth[y].coerceIn(-qMax, qMax)
        var fieldMax = 0.0
        for (y in 0 until height) fieldMax = max(fieldMax, abs(smooth[y]))
        if (fieldMax < LEVEL_MIN_MEDIAN) {
            DocDiag.text = "lev_skip_qmax${(fieldMax * 1000).roundToInt()}"
            Log.i("DocScan", "$tag 未启用（连续场最大倾角 ${(fieldMax * 1000).roundToInt()}‰）")
            return work to ink
        }
        Log.i(
            "DocScan",
            "$tag 连续倾角场 带宽 ${bw.roundToInt()}行 " +
                "${(smooth[0] * 1000).roundToInt()}‰ → ${(smooth[height - 1] * 1000).roundToInt()}‰",
        )
        DocDiag.text = "lev_ok_n${n}_q${(fieldMax * 1000).roundToInt()}"

        // 竖直位移 v(x) = −q·(x−cx)；两端要取到页外，所以上下各补一段白纸再裁掉同样高。
        var vMin = 0.0
        var vMax = 0.0
        for (y in 0 until height) {
            val e0 = -smooth[y] * (0 - cx)
            val e1 = -smooth[y] * ((width - 1) - cx)
            vMin = min(vMin, min(e0, e1))
            vMax = max(vMax, max(e0, e1))
        }
        val padTop = max(0, (-vMin).roundToInt() + 1)
        val padBottom = max(0, vMax.roundToInt() + 1)
        val tall = height + padTop + padBottom
        val paper = PAPER_LEVEL.roundToInt()
        val srcWork = IntArray(width * tall) { paper }
        val srcInk = BooleanArray(width * tall)
        work.copyInto(srcWork, padTop * width)
        ink.copyInto(srcInk, padTop * width)

        val outWork = IntArray(width * height) { paper }
        val outInk = BooleanArray(width * height)
        val limit = (tall - 1).toDouble()
        for (y in 0 until height) {
            val q = smooth[y]
            val row = y * width
            for (x in 0 until width) {
                val sy = (padTop + y - q * (x - cx)).coerceIn(0.0, limit)
                val y0 = min(sy.toInt(), tall - 2)
                val ty = (sy - y0).toFloat()
                val i0 = y0 * width + x
                val i1 = i0 + width
                outWork[row + x] =
                    (srcWork[i0] * (1 - ty) + srcWork[i1] * ty).roundToInt().coerceIn(0, 255)
                val m = (if (srcInk[i0]) 1f else 0f) * (1 - ty) + (if (srcInk[i1]) 1f else 0f) * ty
                outInk[row + x] = m > 0.4f
            }
        }

        var most = 0
        for (y in 0 until height) {
            val v = (abs(smooth[y]) * width / 2f).roundToInt()
            if (v > most) most = v
        }
        Log.i("DocScan", "$tag 可信行 ${sampY.size} 条，最大位移 ${most}px")
        return outWork to outInk
    }

    /**
     * 版心在画布上重新落位：把整页内容往下挪一点，顶部留白补齐到「左边留白的宽度」。
     *
     * 拉直（[unbendTop]）是按中位数把页顶那一行归位，一半像素往上跑，标题就顶着纸边了——
     * 用户看到的是「标题直接偏到上方去了」。改尺寸不是办法（那等于裁纸），挪内容才是排版：
     * 上方补白纸、下方那段成片留白跟着让出来，页高和版心宽度一个像素都不变。
     *
     * 只往下挪不往上挪；底部留白不够就不挪（宁可保持原样，也不切掉正文）。
     */
    private fun settlePage(
        work: IntArray,
        ink: BooleanArray,
        width: Int,
        height: Int,
    ): Pair<IntArray, BooleanArray> {
        // 版心：按行/列墨量找出真正有字的那一块。零星麻点的量撑不满一行，进不来。
        val rowMin = max(2, (width * 0.004f).roundToInt())
        val colMin = max(2, (height * 0.002f).roundToInt())
        val rowInk = IntArray(height)
        val colInk = IntArray(width)
        for (y in 0 until height) {
            val row = y * width
            var c = 0
            for (x in 0 until width) {
                if (ink[row + x]) {
                    c++
                    colInk[x]++
                }
            }
            rowInk[y] = c
        }
        var top = 0
        var bottom = height - 1
        var left = 0
        var right = width - 1
        while (top < bottom && rowInk[top] < rowMin) top++
        while (bottom > top && rowInk[bottom] < rowMin) bottom--
        while (left < right && colInk[left] < colMin) left++
        while (right > left && colInk[right] < colMin) right--
        if (right - left < width / 4 || bottom - top < height / 8) return work to ink

        val want = max(max(left, (height * PAGE_TOP_MIN).roundToInt()), top)
        val slack = height - 1 - bottom
        val shift = min(want - top, slack).coerceAtLeast(0)
        if (shift < 2) {
            Log.i("DocScan", "版心 不挪（顶部留白 ${top}px 左侧 ${left}px 底部余量 ${slack}px）")
            return work to ink
        }
        Log.i("DocScan", "版心 下移 ${shift}px（顶部留白 ${top}px → ${top + shift}px，左侧 ${left}px）")
        val paper = PAPER_LEVEL.roundToInt()
        val outWork = IntArray(width * height) { paper }
        val outInk = BooleanArray(width * height)
        work.copyInto(outWork, shift * width, 0, (height - shift) * width)
        ink.copyInto(outInk, shift * width, 0, (height - shift) * width)
        return outWork to outInk
    }

    /** 最小二乘直线 `y = k x + b`，返回 `[k, b]`。 */
    private fun fitLine(xs: IntArray, ys: FloatArray, n: Int): FloatArray {
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val x = xs[i].toDouble()
            val y = ys[i].toDouble()
            sx += x
            sy += y
            sxx += x * x
            sxy += x * y
        }
        val den = n * sxx - sx * sx
        val k = if (abs(den) < 1e-9) 0.0 else (n * sxy - sx * sy) / den
        return floatArrayOf(k.toFloat(), ((sy - k * sx) / n).toFloat())
    }

    /**
     * 把 [rect] 里的纸渲染成「白纸黑字、纸纹还在」的位图。
     *
     * 出图分两层，都是连续值，**没有一处黑白二值化**：
     *
     *  1. **墨**：Sauvola 判是墨、且比旁边纸白暗 [INK_MIN_DEPTH] 级以上的像素整片留下
     *     （不再逐像素取半高线，那会整段挖掉浅笔画）；判完只糊一轮当抗锯齿，**不再回锐**；
     *  2. **纸纹**：`252 − min(14, 本地落差 × 2)`，纯纸面 238~252。
     *
     * 两层取较暗者：底纹再深也只到 231（浅灰、纸感在），笔画再浅也落得比它深（不缺笔）。
     *
     * 纸纹层用的不是绝对亮度，而是 `work × 215 / 大半径均值`：卡片上大片的印刷灰渐变
     * （这张样张右半张整片偏灰）会被除掉，而两三像素宽的细纹路、笔画的边都留着。
     * 之前用绝对亮度分界（`work >= 175` 才铺纸纹），底纹比 175 暗的地方就整片越过纸纹层、
     * 按满墨画出来，看着是一地碎黑茬——这就是用户说的「背景压成黑」。
     *
     * [ink] 是清过麻点（[dropBleed]、[dropEdgeJunk]）之后的掩码，只用来挡那些已判为脏块的像素；
     * 不再像上一版那样「涨一格再糊」当门用——那会把墨往外摊一圈，字被加粗、边缘反而更毛。
     * 阈值在 [work] 上现算：几何步骤会挪像素，用挪之前那份会错位一两个像素。
     */
    private fun renderSoft(
        work: IntArray,
        ink: BooleanArray,
        width: Int,
        height: Int,
        rect: IntArray,
        frame: Int = 0,
    ): Bitmap {
        val top = rect[0]
        val bottom = rect[1]
        val left = rect[2]
        val right = rect[3]
        val coreWidth = max(1, right - left)
        val coreHeight = max(1, bottom - top)
        val outWidth = coreWidth + frame * 2
        val outHeight = coreHeight + frame * 2

        // 判墨：Sauvola 边界 + 比纸白暗够多（见 [INK_MIN_DEPTH]）。
        val mask = deepInkMask(work, ink, width, height)
        // 判完只糊一轮当抗锯齿：笔宽已经落在 Sauvola 边界上，再回锐就会把边重新顶胖。
        val weight = blur3(ByteArray(mask.size) { if (mask[it]) 255.toByte() else 0 }, width, height)
        // 再把糊出来的半透明中间调压实（见 [INK_SOLID_POWER]）：笔宽不变，笔画看着才够黑够完整。
        solidify(weight)

        val coarse = boxMean(work, width, height, coarseRadius(width, height) * 2 + 1)

        // 表格线重画：纸张浮雕的起伏让线的边一格一格地跳（用户说的「边框毛躁」），
        // 而线是长直结构，可以量出来按几何直接画（见 [redrawRules]）。文字不参与。
        val depth = ByteArray(weight.size) { i ->
            (coarse[i] - work[i]).coerceIn(0, 255).toByte()
        }
        redrawRules(weight, mask, depth, width, height)

        val out = IntArray(outWidth * outHeight) { -1 }
        for (y in 0 until coreHeight) {
            val wy = top + y
            val from = wy * width + left
            val to = (y + frame) * outWidth + frame
            for (x in 0 until coreWidth) {
                val i = from + x
                // 墨层：按余量之后的暗度连续落灰，255−w 就是「墨有多实」。
                var value = 255 - (weight[i].toInt() and 0xFF)
                // 纸纹层：纸面落在 [INK_TEXTURE_BASE]，本地比大半径均值暗多少就压多少，封顶 14 级。
                // 这样纸面接近白（扫描王 251），细纹还在，不会糊成一片灰。
                val tex = min(INK_TEXTURE_AMP, ((depth[i].toInt() and 0xFF) * INK_TEXTURE_GAIN).toInt())
                val paper = INK_TEXTURE_BASE - tex
                if (paper < value) value = paper
                value = value.coerceIn(0, 255)
                out[to + x] = (0xFF shl 24) or (value shl 16) or (value shl 8) or value
            }
        }
        return Bitmap.createBitmap(out, outWidth, outHeight, Bitmap.Config.ARGB_8888)
    }

    /**
     * 表格线重画：找出长直的横线/竖线，按量到的线厚，用几何覆盖度把它重新画一遍。
     *
     * 为什么只有线能重画、字不能：线是长直结构，位置（斜率+截距）和线厚都能从整条线上一千多个
     * 干净列里量出来，误差被平均到零点几个像素；字笔画的边界根本量不出来（源图本身虚焦），
     * 只能逐像素判，那就还是跟着纸纹抖。所以这里只碰「撑满四分之一页、厚度不超过 18px」的结构。
     *
     * 线厚取 **FWHM**（垂直剖面上峰值一半处的全宽）：虚焦线的边是对称的，半高处才是真实边界，
     * 取「比纸面暗就算线」会把晕边算进去、线被画粗一倍。
     *
     * 干净列上直接**替换**该列的墨量（就是重画）：纸纹浮雕在原墨量里留下的疙瘩只有这样才能去掉，
     * 取较深者只能补、不能修。有竖笔/字形穿过的列不动原值，只把线补画过去——所以字不会被擦，
     * 线也不会断。
     */
    private fun redrawRules(
        weight: ByteArray,
        ink: BooleanArray,
        depth: ByteArray,
        width: Int,
        height: Int,
    ) {
        redrawAxis(weight, ink, depth, width, height, false)
        redrawAxis(weight, ink, depth, width, height, true)
    }

    /** [redrawRules] 的单方向（横 / 竖）版本，直接改写 [weight]。 */
    private fun redrawAxis(
        weight: ByteArray,
        ink: BooleanArray,
        depth: ByteArray,
        width: Int,
        height: Int,
        vertical: Boolean,
    ) {
        val along = if (vertical) height else width
        val across = if (vertical) width else height
        if (along < 64 || across < 8) return
        val minSpan = (along * RULE_MIN_SPAN).toInt()

        // 1) 横跨线的每一档上，沿线方向有没有一段够长的墨：有就是这条线的一层。
        val on = BooleanArray(across)
        var found = false
        for (c in 0 until across) {
            var run = 0
            for (a in 0 until along) {
                val p = if (vertical) a * width + c else c * width + a
                if (ink[p]) {
                    run++
                    if (run >= minSpan) {
                        on[c] = true
                        found = true
                        break
                    }
                } else {
                    run = 0
                }
            }
        }
        if (!found) return

        // 2) 相邻的档并成一条线（线的像素厚度就是带高）。
        var start = -1
        for (c in 0..across) {
            val hit = c < across && on[c]
            if (hit && start < 0) start = c
            if (!hit && start >= 0) {
                val thick = c - start
                if (thick <= RULE_MAX_THICK) {
                    redrawBand(weight, ink, depth, width, height, vertical, start, c - 1, thick)
                }
                start = -1
            }
        }
    }

    /** 按拟合出的直线与 FWHM 线厚，重画 [bandStart]..[bandEnd] 这一条线。 */
    private fun redrawBand(
        weight: ByteArray,
        ink: BooleanArray,
        depth: ByteArray,
        width: Int,
        height: Int,
        vertical: Boolean,
        bandStart: Int,
        bandEnd: Int,
        thick: Int,
    ) {
        val along = if (vertical) height else width
        val across = if (vertical) width else height
        val axis = (bandStart + bandEnd) / 2

        val clean = IntArray(along)
        val cents = FloatArray(along)
        val isClean = BooleanArray(along)
        val segLo = IntArray(along)
        val segHi = IntArray(along)
        var nc = 0
        var first = -1
        var last = -1
        var bestLen = 0
        var runStart = -1
        var lastInk = -1
        // 只认中轴列上最长的一段连续墨：整列的 min/max 会把标题、远处文字的墨算进来，
        // 线就会被画到表框外面去。段之间隔几个像素是纸纹/虚焦的断点，RULE_RUN_GAP 以内的缝连上。
        for (a in 0 until along) {
            val here = if (vertical) a * width + axis else axis * width + a
            if (!ink[here]) continue
            if (runStart >= 0 && a - lastInk > RULE_RUN_GAP) {
                val len = lastInk - runStart + 1
                if (len > bestLen) {
                    bestLen = len
                    first = runStart
                    last = lastInk
                }
                runStart = -1
            }
            if (runStart < 0) runStart = a
            lastInk = a
        }
        if (runStart >= 0) {
            val len = lastInk - runStart + 1
            if (len > bestLen) {
                bestLen = len
                first = runStart
                last = lastInk
            }
        }
        if (first < 0 || bestLen < (along * 0.2f).toInt()) return

        var found = 0
        for (a in first..last) {
            val here = if (vertical) a * width + axis else axis * width + a
            if (!ink[here]) continue
            found++
            // 量整列（不只在带内）：有竖笔/字形穿过时墨段会长得多，用它认出来。
            var t = axis
            while (t - 1 >= 0 && ink[if (vertical) a * width + t - 1 else (t - 1) * width + a]) t--
            var b = axis
            while (b + 1 < across && ink[if (vertical) a * width + b + 1 else (b + 1) * width + a]) b++
            if (b - t + 1 <= thick * 2 + RULE_CROSS_TOL) {
                clean[nc] = a
                cents[nc] = (t + b + 1) * 0.5f
                isClean[a] = true
                segLo[a] = t
                segHi[a] = b
                nc++
            }
        }
        if (found < (along * 0.2f).toInt() || nc < 8) return

        // 位置：干净列上中心点做最小二乘，误差被上千列平均掉。
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until nc) {
            val x = clean[i].toDouble()
            val y = cents[i].toDouble()
            sx += x
            sy += y
            sxx += x * x
            sxy += x * y
        }
        val den = nc * sxx - sx * sx
        val slope = if (abs(den) < 1e-9) 0.0 else (nc * sxy - sx * sy) / den
        val base = ((sy - slope * sx) / nc).toFloat()

        // 线厚：干净列的垂直剖面叠加后取半高全宽。
        val hw = thick + 6
        val prof = FloatArray(2 * hw + 1)
        var count = 0
        for (i in 0 until nc) {
            val lo = cents[i].toInt() - hw
            if (lo < 0 || lo + 2 * hw >= across) continue
            for (d in 0..2 * hw) {
                val p = if (vertical) clean[i] * width + lo + d else (lo + d) * width + clean[i]
                prof[d] += (depth[p].toInt() and 0xFF).toFloat()
            }
            count++
        }
        if (count < 8) return
        var peak = -1f
        var mid = 0
        for (d in prof.indices) {
            prof[d] /= count
            if (prof[d] > peak) {
                peak = prof[d]
                mid = d
            }
        }
        if (peak < RULE_MIN_DEPTH) return
        val half = peak / 2f
        var lo = mid
        while (lo - 1 >= 0 && prof[lo - 1] >= half) lo--
        var hi = mid
        while (hi + 1 < prof.size && prof[hi + 1] >= half) hi++
        val lineThick = max(2f, (hi - lo + 1).toFloat())
        val h = lineThick / 2f

        // 几何绘制：只按「离中轴多远」算覆盖率，纸纹噪声进不来，线边就是一条数学直线。
        // 干净列先按该列**实测的墨段范围**清空再画（不是按固定宽度清——纸纹让墨段比线厚出好几格，
        // 按固定宽度清会在旁边留下一排碎点，用户一眼就看见）；穿字列只补画，不动原有那一笔。
        // 沿 [first]..[last] 整段画，两端不往外延伸，免得把线画到纸外。
        for (a in first..last) {
            val center = (slope * a).toFloat() + base
            val from = max(0, (center - h).toInt() - 2)
            val till = min(across - 1, (center + h).toInt() + 2)
            if (isClean[a]) {
                val wipeLo = max(0, min(segLo[a], from) - 2)
                val wipeHi = min(across - 1, max(segHi[a], till) + 2)
                for (cc in wipeLo..wipeHi) {
                    val p = if (vertical) a * width + cc else cc * width + a
                    weight[p] = 0
                }
            }
            for (cc in from..till) {
                val cov = (h + 0.5f - abs(cc - center)).coerceIn(0f, 1f)
                val v = (cov * 255f).toInt()
                val p = if (vertical) a * width + cc else cc * width + a
                if (v > (weight[p].toInt() and 0xFF)) weight[p] = v.toByte()
            }
        }
    }

    /**
     * 估倾斜：把墨图缩到 1/4，按角度转一圈，看哪一角的**行投影最尖锐**。
     *
     * 文字排成行，行与行之间是白。图像越正，每一行的墨迹越集中在少数几行上，
     * 行计数的方差就越大；歪着的时候墨被摊到更多行，方差就塌下来。
     * 扫描仪那套 deskew 就是这个思路，比 Hough 直线检测便宜得多，也不用引 OpenCV。
     *
     * 先按 0.5° 粗扫，再在峰值附近按 0.1° 细扫。
     */
    private fun estimateSkew(ink: BooleanArray, width: Int, height: Int): Float {
        val sw = max(1, width / DESKEW_SAMPLE)
        val sh = max(1, height / DESKEW_SAMPLE)
        val small = BooleanArray(sw * sh)
        for (y in 0 until sh) {
            val sourceRow = y * DESKEW_SAMPLE * width
            val targetRow = y * sw
            for (x in 0 until sw) small[targetRow + x] = ink[sourceRow + x * DESKEW_SAMPLE]
        }

        var best = 0f
        var bestScore = -1.0
        fun scan(from: Float, to: Float, step: Float) {
            var angle = from
            while (angle <= to + 1e-3f) {
                val score = rowVariance(small, sw, sh, angle)
                if (score > bestScore) {
                    bestScore = score
                    best = angle
                }
                angle += step
            }
        }
        scan(-DESKEW_LIMIT, DESKEW_LIMIT, DESKEW_COARSE)
        val peak = best
        scan(peak - DESKEW_COARSE, peak + DESKEW_COARSE, DESKEW_FINE)
        return best
    }

    /** 按 [degrees] 旋转后的行投影方差：越大说明行越齐。 */
    private fun rowVariance(mask: BooleanArray, width: Int, height: Int, degrees: Float): Double {
        val radians = Math.toRadians(degrees.toDouble())
        val cos = kotlin.math.cos(radians).toFloat()
        val sin = kotlin.math.sin(radians).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val rows = IntArray(height)
        for (y in 0 until height) {
            val dy = y - cy
            var count = 0
            for (x in 0 until width) {
                val dx = x - cx
                // 反向映射：把目标图的点转回原图取像素
                val sx = (cos * dx + sin * dy + cx).roundToInt()
                val sy = (-sin * dx + cos * dy + cy).roundToInt()
                if (sx in 0 until width && sy in 0 until height && mask[sy * width + sx]) count++
            }
            rows[y] = count
        }
        var sum = 0.0
        var sumSquares = 0.0
        for (v in rows) {
            sum += v
            sumSquares += v.toDouble() * v
        }
        val mean = sum / rows.size
        return sumSquares / rows.size - mean * mean
    }

    /** 按 [degrees] 双线性旋转亮度图；转出去的部分填白（纸色），后面会被内容框裁掉。 */
    private fun rotateGray(src: IntArray, width: Int, height: Int, degrees: Float): IntArray {
        val radians = Math.toRadians(degrees.toDouble())
        val cos = kotlin.math.cos(radians).toFloat()
        val sin = kotlin.math.sin(radians).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val out = IntArray(src.size) { 255 }
        for (y in 0 until height) {
            val dy = y - cy
            val row = y * width
            for (x in 0 until width) {
                val dx = x - cx
                val fx = cos * dx + sin * dy + cx
                val fy = -sin * dx + cos * dy + cy
                val x0 = kotlin.math.floor(fx).toInt()
                val y0 = kotlin.math.floor(fy).toInt()
                if (x0 < 0 || y0 < 0 || x0 >= width - 1 || y0 >= height - 1) continue
                val tx = fx - x0
                val ty = fy - y0
                val i00 = y0 * width + x0
                val i01 = i00 + width
                val top = src[i00] * (1 - tx) + src[i00 + 1] * tx
                val bottom = src[i01] * (1 - tx) + src[i01 + 1] * tx
                out[row + x] = (top * (1 - ty) + bottom * ty).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    /**
     * 内容框：逐行把墨迹按大间隙切成段，只认够长的段，取它们的外框。
     *
     * 不做这一步，纸面外那圈桌面、卡套黑边、卡的透印都会留在图上——
     * 它们比邻域暗、灰度也不浅，二值化一定会把它们画成黑点，靠阈值是清不掉的。
     * 但它们都成不了「一整行」，按行切段一裁就干净了。
     *
     * 返回 `[top, bottom, left, right)`；算不出内容时返回整幅。
     *
     * [band] 是旋转后要整段忽略的边宽（转丢的三角形），从外向里至少收这么多再判内容。
     */
    @Suppress("unused") // 出图现在保留整页（见 3f），这个裁切留着备用
    private fun contentRect(ink: BooleanArray, width: Int, height: Int, band: Int = 0): IntArray {
        val gap = max(6, (width * CONTENT_GAP_RATIO).roundToInt())
        val keep = (width * CONTENT_KEEP_RATIO).roundToInt()
        val from = min(band, max(0, height / 2 - 1))
        val to = max(from, height - from)
        val fromX = min(band, max(0, width / 2 - 1))
        val toX = max(fromX, width - fromX)
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in from until to) {
            val row = y * width
            var start = -1
            var previous = -1
            for (x in fromX until toX) {
                if (!ink[row + x]) continue
                if (start < 0) {
                    start = x
                } else if (x - previous > gap) {
                    if (previous - start + 1 >= keep) {
                        if (start < left) left = start
                        if (previous + 1 > right) right = previous + 1
                        if (y < top) top = y
                        bottom = y + 1
                    }
                    start = x
                }
                previous = x
            }
            if (start >= 0 && previous - start + 1 >= keep) {
                if (start < left) left = start
                if (previous + 1 > right) right = previous + 1
                if (y < top) top = y
                bottom = y + 1
            }
        }
        if (right <= left || bottom <= top) return intArrayOf(0, height, 0, width)
        val padY = (height * CONTENT_PAD).roundToInt()
        val padX = (width * CONTENT_PAD).roundToInt()
        return intArrayOf(
            max(0, top - padY),
            min(height, bottom + padY),
            max(0, left - padX),
            min(width, right + padX),
        )
    }

    /**
     * 清边缘：「整行是墨」的细边 + 「四周空着」的孤立块，就地清掉（把 [ink] 里对应像素置 false）。
     *
     * 这两类都不是文档内容，是拍摄带进来的：
     * - 细边是照片、卡套的硬边，转正之后往往还横贯整幅；贴着页面最外一圈、覆盖率又极高的，
     *   一层层往里清，直到碰上正常内容（正文一行的墨量连 20% 都到不了）。
     * - 孤立块是证件背面的透印字、压在纸边上的另一个章子：四周几十像素内没有别的墨。
     *   判的时候跳过页面最外一圈——那一圈是旋转带的插值灰和照片边，不能当邻居。
     *
     * 只扫两端 [EDGE_ZONE] 的竖条，中间不碰；超过 [EDGE_BLOCK_MAX] 的大块也不碰（表格框、正文都在里头）。
     * 清完再算内容框，右缘那列透印就不会把内容框撑宽。
     */
    private fun dropEdgeJunk(ink: BooleanArray, width: Int, height: Int) {
        // 1. 贴边的整行/整列细边
        val minRows = max(8, (height * EDGE_LINE_MIN).roundToInt())
        var top = 0
        while (top + minRows < height) {
            var n = 0
            val row = top * width
            for (x in 0 until width) if (ink[row + x]) n++
            if (n < width * EDGE_LINE_COVER) break
            java.util.Arrays.fill(ink, row, row + width, false)
            top++
        }
        var bottom = height - 1
        while (bottom - minRows > top) {
            var n = 0
            val row = bottom * width
            for (x in 0 until width) if (ink[row + x]) n++
            if (n < width * EDGE_LINE_COVER) break
            java.util.Arrays.fill(ink, row, row + width, false)
            bottom--
        }
        val minCols = max(8, (width * EDGE_LINE_MIN).roundToInt())
        var left = 0
        while (left + minCols < width) {
            var n = 0
            for (y in 0 until height) if (ink[y * width + left]) n++
            if (n < height * EDGE_LINE_COVER) break
            for (y in 0 until height) ink[y * width + left] = false
            left++
        }
        var right = width - 1
        while (right - minCols > left) {
            var n = 0
            for (y in 0 until height) if (ink[y * width + right]) n++
            if (n < height * EDGE_LINE_COVER) break
            for (y in 0 until height) ink[y * width + right] = false
            right--
        }

        // 2. 两端的孤立块
        val zone = (width * EDGE_ZONE).roundToInt()
        val halo = (width * EDGE_HALO).roundToInt()
        val skip = max(4, (width * EDGE_SKIP).roundToInt())
        val visited = BooleanArray(ink.size)
        var stack = IntArray(1 shl 14)
        var cells = IntArray(1 shl 12)
        for (x in 0 until width) {
            if (x >= zone && x < width - zone) continue
            for (y in 0 until height) {
                val start = y * width + x
                if (!ink[start] || visited[start]) continue
                var count = 0
                var big = false
                var top0 = y
                var bottom0 = y
                var left0 = x
                var right0 = x
                var sp = 0
                stack[sp++] = start
                visited[start] = true
                while (sp > 0) {
                    val i = stack[--sp]
                    if (count >= cells.size) cells = cells.copyOf(cells.size * 2)
                    cells[count++] = i
                    if (count > EDGE_BLOCK_MAX) {
                        big = true
                        break
                    }
                    val cy = i / width
                    val cx = i - cy * width
                    if (cy < top0) top0 = cy
                    if (cy > bottom0) bottom0 = cy
                    if (cx < left0) left0 = cx
                    if (cx > right0) right0 = cx
                    if (cx > 0) { val n = i - 1; if (ink[n] && !visited[n]) { visited[n] = true; if (sp == stack.size) stack = stack.copyOf(stack.size * 2); stack[sp++] = n } }
                    if (cx + 1 < width) { val n = i + 1; if (ink[n] && !visited[n]) { visited[n] = true; if (sp == stack.size) stack = stack.copyOf(stack.size * 2); stack[sp++] = n } }
                    if (cy > 0) { val n = i - width; if (ink[n] && !visited[n]) { visited[n] = true; if (sp == stack.size) stack = stack.copyOf(stack.size * 2); stack[sp++] = n } }
                    if (cy + 1 < height) { val n = i + width; if (ink[n] && !visited[n]) { visited[n] = true; if (sp == stack.size) stack = stack.copyOf(stack.size * 2); stack[sp++] = n } }
                }
                if (big) continue
                // 窗口 = 外接框各方向加 halo；页面最外一圈不计（那是照片边和旋转带，不是邻居）；
                // 自己落在这一圈里的像素也不计——两边都不计，才能干净地比出「窗外有没有别人」。
                val y0 = max(0, top0 - halo)
                val y1 = min(height, bottom0 + halo + 1)
                val x0 = max(0, left0 - halo)
                val x1 = min(width, right0 + halo + 1)
                var outer = 0
                var mine = 0
                for (yy in y0 until y1) {
                    val nearEdgeY = yy < skip || yy >= height - skip
                    val row = yy * width
                    for (xx in x0 until x1) {
                        if (!ink[row + xx]) continue
                        if (nearEdgeY || xx < skip || xx >= width - skip) continue
                        outer++
                    }
                }
                for (k in 0 until count) {
                    val i = cells[k]
                    val cy = i / width
                    val cx = i - cy * width
                    if (cy < skip || cy >= height - skip || cx < skip || cx >= width - skip) continue
                    mine++
                }
                if (outer == mine) {
                    for (k in 0 until count) ink[cells[k]] = false
                }
            }
        }
    }

    /** 够黑就是印刷笔画（相对局部阈值）：小块里有这么暗的像素就不当麻点清。 */
    private const val SOLID_INK = 0.45f

    /** 一条边上有这个比例是墨，就算「带进了背景」，往里让。 */
    private const val DARK_EDGE_RUN = 0.25f

    /**
     * 把框到纸外的那圈背景黑条从内容框里让出去。
     *
     * 自动框点有 1% 左右的误差，纸边外那几像素桌面/裤腿在出图上就是一条黑边；
     * 它本身就贴着内容框的外沿，`contentRect` 按墨的包围盒裁是裁不掉它的。
     * 这里从每一边往里看：整条边上有相当比例是墨就一直让，最多让 [DARK_EDGE_MAX]。
     */
    private fun trimDarkEdge(ink: BooleanArray, width: Int, height: Int, rect: IntArray) {
        val maxShift = max(2, (max(width, height) * DARK_EDGE_MAX).roundToInt())
        fun columnDark(x: Int): Boolean {
            var count = 0
            for (y in rect[0] until rect[1]) if (ink[y * width + x]) count++
            return count > (rect[1] - rect[0]) * DARK_EDGE_RUN
        }
        fun rowDark(y: Int): Boolean {
            var count = 0
            val from = y * width
            for (x in rect[2] until rect[3]) if (ink[from + x]) count++
            return count > (rect[3] - rect[2]) * DARK_EDGE_RUN
        }
        var shift = 0
        while (shift < maxShift && rect[2] + 8 < rect[3] && columnDark(rect[2])) {
            rect[2]++
            shift++
        }
        shift = 0
        while (shift < maxShift && rect[3] - 8 > rect[2] && columnDark(rect[3] - 1)) {
            rect[3]--
            shift++
        }
        shift = 0
        while (shift < maxShift && rect[0] + 8 < rect[1] && rowDark(rect[0])) {
            rect[0]++
            shift++
        }
        shift = 0
        while (shift < maxShift && rect[1] - 8 > rect[0] && rowDark(rect[1] - 1)) {
            rect[1]--
            shift++
        }
    }

    /**
     * 清掉纸面的孤立黑麻点，长条（表格线、条码竖条）一律留。
     *
     * 二值化会把纸面浮雕的零星暗点也判成墨，不清掉看着就是脏；表格线虽然细，
     * 但外接框很长，按「外接框最长边」保护就够，不用判完整的连通域形状。
     *
     * 面积小也不等于脏：上标的负号、句点、小数点都是两三个像素的实心黑块，
     * 只按面积清会把它们一起清掉（结果页里 e^{-x²} 就少了个负号）。
     * 所以再加一条「够黑就留」：块里最暗的像素比局部阈值还暗一大截，就是印刷的笔画。
     */
    private fun dropBleed(ink: BooleanArray, work: IntArray, threshold: IntArray, width: Int, height: Int) {
        val visited = BooleanArray(ink.size)
        // 只在「可能被清掉」的前提下记录格子；一旦面积或跨度超限就停手，省内存也省时间
        val cells = IntArray(BLEED_MIN_AREA)
        var stack = IntArray(1 shl 14)
        var top = 0
        fun push(index: Int) {
            if (top == stack.size) stack = stack.copyOf(stack.size * 2)
            stack[top++] = index
        }
        for (start in ink.indices) {
            if (!ink[start] || visited[start]) continue
            top = 0
            push(start)
            visited[start] = true
            var count = 0
            var minX = start % width
            var maxX = minX
            var minY = start / width
            var maxY = minY
            var solid = false
            var keep = false
            while (top > 0) {
                val index = stack[--top]
                count++
                val y = index / width
                val x = index % width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (count > BLEED_MIN_AREA ||
                    max(maxX - minX + 1, maxY - minY + 1) > BLEED_MIN_SPAN
                ) {
                    // 已经确定要保留：继续走完（保证 visited 覆盖整个连通块），但不再记格子
                    keep = true
                }
                if (!solid && work[index] < threshold[index] * SOLID_INK) solid = true
                if (!keep) cells[count - 1] = index
                // 4 邻域
                if (x > 0 && ink[index - 1] && !visited[index - 1]) {
                    visited[index - 1] = true
                    push(index - 1)
                }
                if (x + 1 < width && ink[index + 1] && !visited[index + 1]) {
                    visited[index + 1] = true
                    push(index + 1)
                }
                if (y > 0 && ink[index - width] && !visited[index - width]) {
                    visited[index - width] = true
                    push(index - width)
                }
                if (y + 1 < height && ink[index + width] && !visited[index + width]) {
                    visited[index + width] = true
                    push(index + width)
                }
            }
            // 浅小块里有一类不是麻点：笔画末段被拍浅了（断口下面那一小截，实测灰度 160 对阈值 188）。
            // 它离字身只有 6 像素，按「浅」清掉就等于把整段笔画抹了，续笔（[INK_BRIDGE_SMALL]）
            // 连碎块都看不见。判据只看结构：够大（能当续笔碎块）+ 紧挨着别处的墨。
            // 留下来不保证出图——还要过「够不够黑」（[INK_MIN_DEPTH]），过不去照样是一片白。
            val tip = !keep && !solid && count >= INK_BRIDGE_MIN &&
                hasInkNearby(ink, minX, minY, maxX, maxY, width, height)
            if (!keep && !solid && !tip) for (i in 0 until count) ink[cells[i]] = false
        }
    }

    /**
     * 从小到大块周围 [INK_BRIDGE_REACH] 内有没有别的墨（不含自己那块的外接框）。
     *
     * 只扫外接框外那圈，省掉「先把自己标出来」的整页数组；一圈几十像素，页面上千个待判小块也够快。
     */
    private fun hasInkNearby(
        ink: BooleanArray,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
        width: Int,
        height: Int,
    ): Boolean {
        val y0 = max(0, minY - INK_BRIDGE_REACH)
        val y1 = min(height - 1, maxY + INK_BRIDGE_REACH)
        val x0 = max(0, minX - INK_BRIDGE_REACH)
        val x1 = min(width - 1, maxX + INK_BRIDGE_REACH)
        for (y in y0..y1) {
            val row = y * width
            if (y in minY..maxY) {
                for (x in x0 until minX) if (ink[row + x]) return true
                for (x in maxX + 1..x1) if (ink[row + x]) return true
            } else {
                for (x in x0..x1) if (ink[row + x]) return true
            }
        }
        return false
    }

    /**
     * 分块直方图均衡（CLAHE 的简化版：不做插值核内的双线性，只做块间插值）。
     *
     * [tiles] 块、每块直方图截到 `clip × 均值`，再按块中心双线性插值。
     */
    private fun clahe(src: IntArray, width: Int, height: Int): IntArray {
        val tiles = CLAHE_TILES
        val tileH = max(1, height / tiles)
        val tileW = max(1, width / tiles)
        val maps = Array(tiles * tiles) { IntArray(256) }
        for (ty in 0 until tiles) {
            for (tx in 0 until tiles) {
                val y0 = ty * tileH
                val x0 = tx * tileW
                val y1 = if (ty == tiles - 1) height else y0 + tileH
                val x1 = if (tx == tiles - 1) width else x0 + tileW
                var count = 0
                val hist = IntArray(256)
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        hist[src[row + x]]++
                        count++
                    }
                }
                if (count == 0) {
                    maps[ty * tiles + tx] = IntArray(256) { it }
                    continue
                }
                // 截顶：把超出部分均摊回整条直方图，抑制平坦区放大噪点
                val limit = max(1, (CLAHE_CLIP * count / 256f).roundToInt())
                var excess = 0
                for (i in 0 until 256) {
                    if (hist[i] > limit) {
                        excess += hist[i] - limit
                        hist[i] = limit
                    }
                }
                val even = excess / 256
                if (even > 0) for (i in 0 until 256) hist[i] += even
                var cumulative = 0
                for (i in 0 until 256) {
                    cumulative += hist[i]
                    maps[ty * tiles + tx][i] =
                        (cumulative.toLong() * 255 / max(1, count)).toInt().coerceIn(0, 255)
                }
            }
        }

        val out = IntArray(src.size)
        val ys = IntArray(height)
        val yws = FloatArray(height)
        for (y in 0 until height) {
            val f = y.toFloat() / tileH - 0.5f
            val base = f.floorInt()
            ys[y] = when {
                base < 0 -> 0
                base >= tiles - 1 -> tiles - 1
                else -> base
            }
            yws[y] = when {
                base < 0 -> 0f
                base >= tiles - 1 -> 0f
                else -> (f - base).coerceIn(0f, 1f)
            }
        }
        for (y in 0 until height) {
            val row = y * width
            val ty0 = ys[y] * tiles
            val ty1 = min(tiles - 1, ys[y] + 1) * tiles
            val wy = yws[y]
            for (x in 0 until width) {
                val f = x.toFloat() / tileW - 0.5f
                val base = f.floorInt()
                val tx0 = when {
                    base < 0 -> 0
                    base >= tiles - 1 -> tiles - 1
                    else -> base
                }
                val tx1 = min(tiles - 1, tx0 + 1)
                val wx = when {
                    base < 0 -> 0f
                    base >= tiles - 1 -> 0f
                    else -> (f - base).coerceIn(0f, 1f)
                }
                val v = src[row + x]
                val top = maps[ty0 + tx0][v] * (1 - wx) + maps[ty0 + tx1][v] * wx
                val bottom = maps[ty1 + tx0][v] * (1 - wx) + maps[ty1 + tx1][v] * wx
                out[row + x] = (top * (1 - wy) + bottom * wy).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    /** 滑动窗口均值（可分离：先横后纵），O(1)/像素，边界按窗口实际覆盖的像素数算。 */
    private fun boxMean(src: IntArray, width: Int, height: Int, window: Int): IntArray {
        val radius = max(1, window / 2)
        val horizontal = IntArray(src.size)
        for (y in 0 until height) {
            val row = y * width
            var sum = 0
            for (i in 0..min(width - 1, radius)) sum += src[row + i]
            var count = min(width - 1, radius) + 1
            for (x in 0 until width) {
                horizontal[row + x] = sum / count
                val enter = x + radius + 1
                if (enter < width) {
                    sum += src[row + enter]
                    count++
                }
                val leave = x - radius
                if (leave >= 0) {
                    sum -= src[row + leave]
                    count--
                }
            }
        }
        val out = IntArray(src.size)
        for (x in 0 until width) {
            var sum = 0
            for (i in 0..min(height - 1, radius)) sum += horizontal[i * width + x]
            var count = min(height - 1, radius) + 1
            for (y in 0 until height) {
                out[y * width + x] = sum / count
                val enter = y + radius + 1
                if (enter < height) {
                    sum += horizontal[enter * width + x]
                    count++
                }
                val leave = y - radius
                if (leave >= 0) {
                    sum -= horizontal[leave * width + x]
                    count--
                }
            }
        }
        return out
    }

    /**
     * 判墨：Sauvola 说这是墨，并且比旁边纸白暗够多级，就留下。
     *
     * 以前还逐像素过两道相对闸（5×5 内最暗点够黑、落在笔半高线以下），想用「每笔自身的中点」
     * 把浓笔画收窄、浅笔画留住。实测方向错了：浅笔画沿长度方向本来就明暗不均，浅处凑不出
     * 深点、更够不到半高线，于是整段被挖掉——整页的断笔、缺笔全出在这里，与缩放无关。
     * 现在只留 [INK_MIN_DEPTH] 一道绝对判据，笔宽交给 Sauvola 的边界，浓淡两头都连续。
     * 纸纹、页边脏块靠后面的结构判据（[dropIsolatedBlobs]）清，不靠这道闸。
     */
    private fun deepInkMask(work: IntArray, ink: BooleanArray, width: Int, height: Int): BooleanArray {
        val peak = IntArray(work.size)
        val paper = IntArray(work.size)
        val scratch = IntArray(work.size)
        extremeFilter(work, width, height, INK_PEAK_RADIUS, takeMin = true, dst = peak, tmp = scratch)
        extremeFilter(work, width, height, INK_PAPER_RADIUS, takeMin = false, dst = paper, tmp = scratch)
        val mask = BooleanArray(work.size)
        for (i in mask.indices) {
            if (!ink[i]) continue
            if (paper[i] - work[i] <= INK_MIN_DEPTH) continue
            mask[i] = true
        }
        // 纸纤维、麻点过了半高线也是一两个像素的孤立块，按面积清掉（见 [INK_SPECK_AREA]）。
        dropSpecks(mask, width, height, INK_SPECK_AREA)
        // 还剩一类脏：页边、纸缝那种几十上百像素的块，半高线也照样过（见 [INK_BLOB_AREA]）。
        // 判据只能用结构——真笔画连着字，脏点孤零零浮在空白里。
        for (i in scratch.indices) scratch[i] = paper[i] - work[i]
        dropIsolatedBlobs(mask, scratch, width, height)
        // 最后把「一步之遥的笔画末段」接回去：这一步只会多出十几像素的短连接，
        // 不动亮度、不改笔宽，所以放在所有判据之后最安全（见 [INK_BRIDGE_SMALL]）。
        bridgeGaps(mask, ink, scratch, paper, peak, width, height)
        return mask
    }

    /**
     * 断口续笔：把离字身 [INK_BRIDGE_REACH] 以内、指向字身的笔画末段接回去。
     *
     * 为什么不能靠亮度补：这段源图只比纸暗 20~45 级，而这纸的纸纹落差 p99 就有 118 级
     * （见 [INK_BLOB_AREA] 的注释），阈值放到能吃进它，整页纸纹一起变黑。
     * 所以只能按结构判——同时满足四条才接：
     *
     * 1. 碎块面积 8~[INK_BRIDGE_SMALL]，自身平均暗度 ≥ [INK_BRIDGE_DEPTH]（是笔画末段，不是灰）；
     *    碎块来源有两种：判墨留下的小块，以及「Sauvola 判是墨、整片不够深」被筛掉的浅墨末段
     *    （见 [bridgeGaps] 里的 1b）；
     * 2. 碎块自己的主轴指向断口（|cos| ≥ [INK_BRIDGE_ALIGN]），即它就是这道笔画的延伸；
     * 3. 接触点处字身是**细笔画**（9×9 窗口 8~[INK_BRIDGE_THIN_MAX] 像素），不是厚块或交汇疙瘩；
     * 4. 断口沿途有 ≥ [INK_BRIDGE_FILL] 的像素确实是浅墨，纯白断口不接；
     * 5. 落点那块墨装得进一个字的窗口（见 [landingBlockFits]），不是表格线/边框那种长条。
     *
     * 五条全过才画，实测整页只补几处、全部落在笔画末段上。
     * 少了第 5 条会从表格线/边框上长出几十根小毛刺（补 89 处，多数在空白区）；
     * 少了任何一条，整页会冒出三四百根横穿文字的斜划痕（试过，见 FEATURE-CHECKLIST）。
     * 补线走 3px（中线 + 垂直方向两格，见 [INK_BRIDGE_HALF]），渲染后与字身同墨。
     */
    private fun bridgeGaps(
        mask: BooleanArray,
        ink: BooleanArray,
        depth: IntArray,
        paper: IntArray,
        peak: IntArray,
        width: Int,
        height: Int,
    ) {
        val n = width * height
        // 1) 标块。大块只需要知道「它是大块」，不记像素（整页大块连起来是上百万像素）；
        //    8~80 的小块要留像素表，续笔时要算主轴、找最近点。
        //    state: 0 未看 / 1 大块 / 2 小块（含小于 8 的麻点）/ 3 中等块（81~149，不能当落点）
        val state = ByteArray(n)
        val smalls = ArrayList<IntArray>()
        val buf = IntArray(INK_BRIDGE_BIG + 2)
        var stack = IntArray(1 shl 10)
        for (start in 0 until n) {
            if (!mask[start] || state[start] != 0.toByte()) continue
            var top = 0
            var count = 0
            stack[top++] = start
            state[start] = 1
            while (top > 0) {
                val i = stack[--top]
                if (count < buf.size) buf[count] = i
                count++
                val y = i / width
                val x = i - y * width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    val row = ny * width
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val j = row + nx
                        if (!mask[j] || state[j] != 0.toByte()) continue
                        state[j] = 1
                        if (top == stack.size) stack = stack.copyOf(stack.size * 2)
                        stack[top++] = j
                    }
                }
            }
            if (count <= INK_BRIDGE_SMALL) {
                val cells = IntArray(count)
                System.arraycopy(buf, 0, cells, 0, count)
                for (c in cells) state[c] = 2
                if (count >= INK_BRIDGE_MIN) smalls.add(cells)
            } else if (count < INK_BRIDGE_BIG) {
                for (c in 0 until min(count, buf.size)) state[buf[c]] = 3
            }
        }

        // 1b) 浅墨末段：Sauvola 判成墨、但整块过不了半高线（这一笔太浅），所以它根本不在掩码里，
        //     上面按掩码找碎块永远看不到它，续笔也就无从接起。A1 的「A」左腿就是这样：
        //     收笔那一节只剩 15 级浅痕，整块被判纸纹抹掉，字身和端头之间就留了个断口。
        //     这里把它当候选送进同一套判据——落在字身、主轴指向断口、断口有浅墨、落点装得下，
        //     五条全过才画，过的同时连它自己的像素一起补上（否则只有桥、端头还是空的）。
        //     state 复用：4 = 已经看过（不是掩码块，不再当落点）。
        val tipBuf = IntArray(INK_BRIDGE_SMALL + 1)
        for (start in 0 until n) {
            if (mask[start] || !ink[start] || state[start] != 0.toByte()) continue
            var top = 0
            var count = 0
            stack[top++] = start
            state[start] = 4
            while (top > 0) {
                val i = stack[--top]
                if (count <= INK_BRIDGE_SMALL) tipBuf[count] = i
                count++
                val y = i / width
                val x = i - y * width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    val row = ny * width
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val j = row + nx
                        if (mask[j] || !ink[j] || state[j] != 0.toByte()) continue
                        state[j] = 4
                        if (top == stack.size) stack = stack.copyOf(stack.size * 2)
                        stack[top++] = j
                    }
                }
            }
            if (count in INK_BRIDGE_MIN..INK_BRIDGE_SMALL) {
                val cells = IntArray(count)
                System.arraycopy(tipBuf, 0, cells, 0, count)
                smalls.add(cells)
            }
        }

        // 2) 逐个碎块找落点，四条判据都过才接。
        val lineY = IntArray(INK_BRIDGE_REACH + 1)
        val lineX = IntArray(INK_BRIDGE_REACH + 1)
        for (cells in smalls) {
            val area = cells.size
            var sy = 0
            var sx = 0
            var dsum = 0
            for (i in cells) {
                val y = i / width
                sy += y
                sx += i - y * width
                dsum += depth[i]
            }
            if (dsum / area < INK_BRIDGE_DEPTH) continue
            val cy = sy / area
            val cx = sx / area

            // 2a) 窗口内最近的「大块」像素，以及碎块这一侧对应的接触像素。
            var bestD = Int.MAX_VALUE
            var ay = -1
            var ax = -1
            var by = 0
            var bx = 0
            val y0 = max(0, cy - INK_BRIDGE_REACH - 1)
            val y1 = min(height, cy + INK_BRIDGE_REACH + 2)
            val x0 = max(0, cx - INK_BRIDGE_REACH - 1)
            val x1 = min(width, cx + INK_BRIDGE_REACH + 2)
            for (y in y0 until y1) {
                val row = y * width
                for (x in x0 until x1) {
                    val j = row + x
                    if (!mask[j] || state[j] != 1.toByte()) continue
                    for (i in cells) {
                        val iy = i / width
                        val dy = iy - y
                        val dx = i - iy * width - x
                        val dd = dy * dy + dx * dx
                        if (dd < bestD) {
                            bestD = dd
                            ay = y
                            ax = x
                            by = iy
                            bx = i - iy * width
                        }
                    }
                }
            }
            if (ay < 0 || bestD > INK_BRIDGE_REACH * INK_BRIDGE_REACH) continue

            // 2a-2) 别停在拐角上：最近点经常落在横梁/交汇的角上，照直连过去会在接缝处拐个弯。
            //      附近有窄笔画的中线就改接到中线上（见 [refineLanding]）。
            val picked = refineLanding(mask, ax, ay, bx, by, cells, width, height)
            if (picked != null) {
                ay = picked[0]
                ax = picked[1]
            }

            val vx = (ax - bx).toFloat()
            val vy = (ay - by).toFloat()
            val norm = kotlin.math.sqrt(vx * vx + vy * vy)
            if (norm < 2.5f) continue

            // 2b) 碎块主轴必须指向断口（|cos| 与符号无关，主轴是条直线）。
            if (area < 5) continue
            var mxx = 0f
            var myy = 0f
            var mxy = 0f
            for (i in cells) {
                val iy = i / width - cy
                val ix = i - (i / width) * width - cx
                mxx += (ix * ix).toFloat()
                myy += (iy * iy).toFloat()
                mxy += (ix * iy).toFloat()
            }
            val theta = 0.5f * kotlin.math.atan2(2f * mxy, mxx - myy)
            val align = abs(kotlin.math.cos(theta) * vx / norm + kotlin.math.sin(theta) * vy / norm)
            if (align < INK_BRIDGE_ALIGN) continue

            // 2c) 接触点处必须是细笔画：9×9 窗口内这一块有多少像素（数到 70 就不用再数）。
            val thin = windowBlobSize(mask, ax, ay, 4, width, height)
            if (thin < INK_BRIDGE_MIN || thin > INK_BRIDGE_THIN_MAX) continue

            // 2d) 断口沿途确实有浅墨（不是一片纯纸白）。
            val steps = max(abs(ay - by), abs(ax - bx)) + 1
            if (steps > lineY.size) continue
            var filled = 0
            for (k in 0 until steps) {
                val t = if (steps == 1) 0f else k.toFloat() / (steps - 1)
                val y = (ay + (by - ay) * t).roundToInt()
                val x = (ax + (bx - ax) * t).roundToInt()
                lineY[k] = y
                lineX[k] = x
                val p = y * width + x
                if (paper[p] - peak[p] > INK_BRIDGE_SOFT_GATE && depth[p] > INK_BRIDGE_SOFT_FLOOR) filled++
            }
            if (filled.toFloat() / steps < INK_BRIDGE_FILL) continue

            // 2e) 落点那块墨是一个字的大小，不是表格线/边框那种长条（见 [landingBlockFits]）。
            if (!landingBlockFits(mask, ax, ay, sauvolaRadius(width, height), width, height)) continue

            // 3) 画出来：中线 + 4 邻域（见 [paintStroke]），任何走向都是 3px，渲染后与字身同墨。
            //    cells 是浅墨末段时它自己也得补上，不然只接出一根桥、端头那块还是空的。
            for (i in cells) mask[i] = true
            for (k in 0 until steps) paintStroke(mask, lineX[k], lineY[k], width, height)
        }
    }

    /**
     * 把落点从「拐角」挪回「笔画中线」：返回更合适的落点 [y,x]，没有就返回 null（保持原落点）。
     *
     * 为什么需要：碎块的最近点几乎总落在字身笔画的**角**上（横梁下沿、两笔交汇的疙瘩）。
     * 从角上直连过去，接出来的线跟笔画本身的斜度不一致，接缝处就会出现一个急弯/缺口——
     * 实测 A 的左腿：最近点是 (278,148)（横梁左下的角），连出来的线斜率是腿的两倍，
     * 中间一段看着像补丁；改接到腿的中线 (276,146) 后，补线跟上面的腿是同一条斜线。
     *
     * 做法：在落点上方 2×[INK_BRIDGE_REACH] 内找**窄笔画**（行内连续宽度 ≤ [INK_BRIDGE_NARROW]）
     * 的中心像素，和碎块像素一起拟合一道直线，取这条线上、离碎块最近的那个窄中心作为落点。
     * 找不到（附近本来就没有细笔画）就返回 null，仍按最近的角连——那只在本来就有角度的地方出现。
     */
    private fun refineLanding(
        mask: BooleanArray,
        ax0: Int,
        ay0: Int,
        bx: Int,
        by: Int,
        cells: IntArray,
        width: Int,
        height: Int,
    ): IntArray? {
        val reach = INK_BRIDGE_REACH
        var n = 0
        val py = IntArray(96)
        val px = IntArray(96)
        val yStart = max(0, ay0 - reach * 2)
        for (y in yStart..ay0) {
            val row = y * width
            var x = max(0, ax0 - 6)
            val xEnd = min(width - 1, ax0 + 2)
            while (x <= xEnd) {
                if (!mask[row + x]) {
                    x++
                    continue
                }
                var l = x
                while (l > 0 && mask[row + l - 1]) l--
                var r = x
                while (r < width - 1 && mask[row + r + 1]) r++
                val w = r - l + 1
                if (w <= INK_BRIDGE_NARROW) {
                    val c = (l + r) / 2
                    val dy = y - by
                    val dx = c - bx
                    if (dx * dx + dy * dy <= reach * reach * 4 && n < py.size) {
                        py[n] = y
                        px[n] = c
                        n++
                    }
                }
                x = r + 1
            }
        }
        if (n < 4) return null

        // 窄笔画中心 + 碎块像素一起拟合主轴（都是像素的二阶矩，不需要额外数组）。
        var cnt = 0
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val x = px[i].toDouble()
            val y = py[i].toDouble()
            sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y; cnt++
        }
        for (i in cells) {
            val y = i / width
            val x = (i - y * width).toDouble()
            val yd = y.toDouble()
            sx += x; sy += yd; sxx += x * x; syy += yd * yd; sxy += x * yd; cnt++
        }
        if (cnt < 8) return null
        val mx = sx / cnt
        val my = sy / cnt
        val cxx = sxx / cnt - mx * mx
        val cyy = syy / cnt - my * my
        val cxy = sxy / cnt - mx * my
        val theta = 0.5 * kotlin.math.atan2(2.0 * cxy, cxx - cyy)
        var ux = kotlin.math.cos(theta)
        var uy = kotlin.math.sin(theta)
        // 方向朝向原落点那一侧
        if (ux * (ax0 - mx) + uy * (ay0 - my) < 0.0) {
            ux = -ux
            uy = -uy
        }
        var bestY = -1
        var bestX = -1
        var bestD = Int.MAX_VALUE
        for (i in 0 until n) {
            val ex = px[i] - mx
            val ey = py[i] - my
            if (ex * ux + ey * uy <= 0.0) continue
            if (abs(-ex * uy + ey * ux) > 2.5) continue
            val dy = py[i] - by
            val dx = px[i] - bx
            val dd = dx * dx + dy * dy
            if (dd <= reach * reach && dd < bestD) {
                bestD = dd
                bestY = py[i]
                bestX = px[i]
            }
        }
        if (bestY < 0) return null
        return intArrayOf(bestY, bestX)
    }

    /**
     * 落点处那一块墨，装不装得进 (2R+1)² 的窗口（R 取 [sauvolaRadius]，约一个字高）。
     *
     * 缺笔的落点是一个字——几十像素见方，装得下；从表格线、边框上垂下来的小毛刺，
     * 落点是几百像素长的直线或整片连通块，一格窗口装不下。这一条就是「别到处强行连线」
     * 的本质判据：与笔画朝向、明暗、瓶颈都无关，只看落点是不是「字的尺寸」。
     * 实测：不加这条整页补 89 处（多数是表格线上的毛刺），加上只剩 5 处且全在文字里；
     * 窗口放宽到 48 格又放进表格线毛刺（补 25 处），所以半径必须按图幅缩放。
     */
    private fun landingBlockFits(
        mask: BooleanArray,
        cx: Int,
        cy: Int,
        radius: Int,
        width: Int,
        height: Int,
    ): Boolean {
        val x0 = max(0, cx - radius)
        val y0 = max(0, cy - radius)
        val x1 = min(width, cx + radius + 1)
        val y1 = min(height, cy + radius + 1)
        val w = x1 - x0
        val h = y1 - y0
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        val start = (cy - y0) * w + (cx - x0)
        seen[start] = true
        stack[top++] = start
        while (top > 0) {
            val l = stack[--top]
            val ly = l / w
            val lx = l - ly * w
            val y = y0 + ly
            val x = x0 + lx
            // 碰到窗口边（且这条边不在图边上）说明这一块比一个字还大——表格线、边框，不接。
            if ((x == x0 && x0 > 0) || (x == x1 - 1 && x1 < width) ||
                (y == y0 && y0 > 0) || (y == y1 - 1 && y1 < height)
            ) return false
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < y0 || ny >= y1) continue
                val nly = ny - y0
                val row = ny * width
                for (dx in -1..1) {
                    val nx = x + dx
                    if (nx < x0 || nx >= x1) continue
                    val nl = nly * w + (nx - x0)
                    if (seen[nl] || !mask[row + nx]) continue
                    seen[nl] = true
                    stack[top++] = nl
                }
            }
        }
        return true
    }

    /**
     * [cx],[cy] 为中心、半径 [radius] 的窗口里，和中心连成一块的墨有多少像素（数到 70 就停）。
     *
     * 只用来判「接触点是不是一道细笔画」：备选落点旁边可能紧挨着别的字，
     * 把整个窗口的墨都数进去就会误判成厚块，所以必须只数连通的那一块。
     */
    private fun windowBlobSize(
        mask: BooleanArray,
        cx: Int,
        cy: Int,
        radius: Int,
        width: Int,
        height: Int,
    ): Int {
        val w = radius * 2 + 1
        val x0 = cx - radius
        val y0 = cy - radius
        val seen = BooleanArray(w * w)
        val stack = IntArray(w * w)
        var top = 0
        var count = 0
        val startLocal = radius * w + radius
        if (!mask[cy * width + cx]) return 0
        seen[startLocal] = true
        stack[top++] = startLocal
        while (top > 0) {
            val l = stack[--top]
            count++
            if (count > INK_BRIDGE_THIN_MAX) return count
            val ly = l / w
            val lx = l - ly * w
            val y = y0 + ly
            val x = x0 + lx
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                val nly = ny - y0
                if (nly < 0 || nly >= w) continue
                val row = ny * width
                for (dx in -1..1) {
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val nlx = nx - x0
                    if (nlx < 0 || nlx >= w) continue
                    val nl = nly * w + nlx
                    if (seen[nl] || !mask[row + nx]) continue
                    seen[nl] = true
                    stack[top++] = nl
                }
            }
        }
        return count
    }

    /**
     * 可分离的滑动窗口极值（min/max），O(1)/像素，边界按最近的边缘像素算。
     *
     * 半高线要的是「这一笔自己多黑」和「旁边纸多白」，两个半径都很小（2 / 7 格），
     * 用单调队列而不是排序：与 [boxMean] 同量级，只多一次比较。
     */
    private fun extremeFilter(
        src: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        takeMin: Boolean,
        dst: IntArray,
        tmp: IntArray,
    ) {
        val win = 2 * radius + 1
        val pos = IntArray(max(width, height) + 1)
        val vals = IntArray(max(width, height) + 1)
        for (y in 0 until height) {
            val row = y * width
            var head = 0
            var tail = 0
            for (k in 0 until width + 2 * radius) {
                val x = (k - radius).coerceIn(0, width - 1)
                val v = src[row + x]
                while (tail > head && (if (takeMin) vals[tail - 1] >= v else vals[tail - 1] <= v)) tail--
                pos[tail] = k
                vals[tail] = v
                tail++
                while (pos[head] <= k - win) head++
                val center = k - radius
                if (center in 0 until width) tmp[row + center] = vals[head]
            }
        }
        for (x in 0 until width) {
            var head = 0
            var tail = 0
            for (k in 0 until height + 2 * radius) {
                val y = (k - radius).coerceIn(0, height - 1)
                val v = tmp[y * width + x]
                while (tail > head && (if (takeMin) vals[tail - 1] >= v else vals[tail - 1] <= v)) tail--
                pos[tail] = k
                vals[tail] = v
                tail++
                while (pos[head] <= k - win) head++
                val center = k - radius
                if (center in 0 until height) dst[center * width + x] = vals[head]
            }
        }
    }

    /**
     * 清掉面积不超过 [maxArea] 的孤立块（纸纤维、喷墨麻点）。
     *
     * 半高线是相对判据：纸面比纸白暗 20~45 级的小点也能过线，留着就是整页脏。
     * 真笔画最小的偏旁也远大于 6 像素，按面积清不会啃到字。
     */
    private fun dropSpecks(mask: BooleanArray, width: Int, height: Int, maxArea: Int) {
        val visited = BooleanArray(mask.size)
        val cells = IntArray(maxArea + 1)
        var stack = IntArray(1 shl 10)
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var top = 0
            var count = 0
            var keep = false
            stack[top++] = start
            visited[start] = true
            while (top > 0) {
                val i = stack[--top]
                cells[count++] = i
                if (count > maxArea) {
                    keep = true
                    break
                }
                val y = i / width
                val x = i - y * width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val j = ny * width + nx
                        if (!mask[j] || visited[j]) continue
                        visited[j] = true
                        if (top == stack.size) stack = stack.copyOf(stack.size * 2)
                        stack[top++] = j
                    }
                }
            }
            if (!keep) for (c in 0 until count) mask[cells[c]] = false
        }
    }

    /**
     * 清掉「孤零零浮在空白里、又不够黑」的小块（页边脏点、纸缝、胶印麻点）。
     *
     * 为什么单靠半高线不够：它判的是相对落差，而页边那块纸本身比纸白暗 60~100 级，
     * 与浅笔画（「A」左腿下半段只暗 35 级，且连着字）完全同量级，靠亮度分不开。
     * 分得开的只有结构——真笔画连着一整片字，脏点孤立地浮在空白里。
     * 所以规则是：面积够大（[INK_BLOB_AREA]）或够黑（[INK_BLOB_DEEP]）就算墨；
     * 其余小块只有落在这些墨块 [INK_BLOB_NEAR] 像素以内才留。
     * 这样页边那些几十像素的块全清掉，字旁边的浅笔画碎段照旧保住。
     *
     * 三遍都是线性的：标块 → 把墨块横竖各扩 [INK_BLOB_NEAR] 格 → 回看小块挨不挨着。
     */
    private fun dropIsolatedBlobs(mask: BooleanArray, depth: IntArray, width: Int, height: Int) {
        val n = width * height
        val zero = 0.toByte()
        val one = 1.toByte()
        val two = 2.toByte()
        val three = 3.toByte()
        val label = ByteArray(n)              // 0 未看 / 1 待定 / 2 保住的墨 / 3 看过
        val cells = IntArray(INK_BLOB_AREA + 2)
        var stack = IntArray(1 shl 10)

        // 第一遍：标连通块，顺手判定「无条件保住」。超过面积上限的块只标记不记录，省内存。
        for (start in 0 until n) {
            if (!mask[start] || label[start] != zero) continue
            var top = 0
            var count = 0
            var deepest = 0
            var keep = false
            stack[top++] = start
            label[start] = one
            while (top > 0) {
                val i = stack[--top]
                if (count < cells.size) cells[count] = i
                count++
                val d = depth[i]
                if (d > deepest) deepest = d
                if (!keep && (count > INK_BLOB_AREA || deepest >= INK_BLOB_DEEP)) {
                    keep = true
                    for (c in 0 until min(count, cells.size)) label[cells[c]] = two
                }
                if (keep) label[i] = two
                val y = i / width
                val x = i - y * width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    val row = ny * width
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val j = row + nx
                        if (!mask[j] || label[j] != zero) continue
                        label[j] = one
                        if (top == stack.size) stack = stack.copyOf(stack.size * 2)
                        stack[top++] = j
                    }
                }
            }
        }

        // 第二遍：把墨块横竖各扩 [INK_BLOB_NEAR] 格，得到「字的地盘」。两遍都是滑动窗口，行优先。
        val wide = BooleanArray(n)
        val near = BooleanArray(n)
        val r = INK_BLOB_NEAR
        for (y in 0 until height) {
            val row = y * width
            var acc = 0
            for (x in 0..min(r, width - 1)) if (label[row + x] == two) acc++
            for (x in 0 until width) {
                wide[row + x] = acc > 0
                if (x - r >= 0 && label[row + x - r] == two) acc--
                if (x + r + 1 < width && label[row + x + r + 1] == two) acc++
            }
        }
        val counter = IntArray(width)
        for (y in 0..min(r, height - 1)) {
            val row = y * width
            for (x in 0 until width) if (wide[row + x]) counter[x]++
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) near[row + x] = counter[x] > 0
            if (y - r >= 0) {
                val up = (y - r) * width
                for (x in 0 until width) if (wide[up + x]) counter[x]--
            }
            if (y + r + 1 < height) {
                val down = (y + r + 1) * width
                for (x in 0 until width) if (wide[down + x]) counter[x]++
            }
        }

        // 第三遍：小块挨着字就留，孤立就清。小块面积已经被 [INK_BLOB_AREA] 限住，装得下。
        for (start in 0 until n) {
            if (label[start] != one) continue
            var top = 0
            var count = 0
            var touch = false
            stack[top++] = start
            label[start] = three
            while (top > 0) {
                val i = stack[--top]
                cells[count++] = i
                if (near[i]) touch = true
                val y = i / width
                val x = i - y * width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    val row = ny * width
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val j = row + nx
                        if (label[j] != one) continue
                        label[j] = three
                        if (top == stack.size) stack = stack.copyOf(stack.size * 2)
                        stack[top++] = j
                    }
                }
            }
            if (touch) {
                for (c in 0 until count) label[cells[c]] = two
            } else {
                for (c in 0 until count) mask[cells[c]] = false
            }
        }
    }

    /**
     * 光照背景：先按 [BG_BLOCK] 分块取均值降到低频，再模糊两遍抹掉块缝，
     * 最后双线性插值回原尺寸。整幅只剩“纸面本来多亮”，字与线被平均掉。
     */
    private fun background(gray: IntArray, width: Int, height: Int): IntArray {
        val cols = (width + BG_BLOCK - 1) / BG_BLOCK
        val rows = (height + BG_BLOCK - 1) / BG_BLOCK
        var low = FloatArray(cols * rows)
        for (by in 0 until rows) {
            val y0 = by * BG_BLOCK
            val y1 = min(height, y0 + BG_BLOCK)
            for (bx in 0 until cols) {
                val x0 = bx * BG_BLOCK
                val x1 = min(width, x0 + BG_BLOCK)
                var sum = 0
                var count = 0
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        sum += gray[row + x]
                        count++
                    }
                }
                low[by * cols + bx] = if (count == 0) 0f else sum.toFloat() / count
            }
        }
        // 两遍 3×3 盒式模糊抹掉块缝（边缘按实际覆盖的块数算）
        for (pass in 0 until 2) {
            val next = FloatArray(low.size)
            for (by in 0 until rows) {
                for (bx in 0 until cols) {
                    var sum = 0f
                    var count = 0
                    for (dy in -1..1) {
                        val ny = by + dy
                        if (ny < 0 || ny >= rows) continue
                        for (dx in -1..1) {
                            val nx = bx + dx
                            if (nx < 0 || nx >= cols) continue
                            sum += low[ny * cols + nx]
                            count++
                        }
                    }
                    next[by * cols + bx] = sum / count
                }
            }
            low = next
        }
        // 双线性插值回原尺寸
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val fy = (y + 0.5f) / BG_BLOCK - 0.5f
            val y0 = fy.floorInt().coerceIn(0, rows - 1)
            val y1 = min(rows - 1, y0 + 1)
            val wy = (fy - y0).coerceIn(0f, 1f)
            val row = y * width
            for (x in 0 until width) {
                val fx = (x + 0.5f) / BG_BLOCK - 0.5f
                val x0 = fx.floorInt().coerceIn(0, cols - 1)
                val x1 = min(cols - 1, x0 + 1)
                val wx = (fx - x0).coerceIn(0f, 1f)
                val top = low[y0 * cols + x0] * (1 - wx) + low[y0 * cols + x1] * wx
                val bottom = low[y1 * cols + x0] * (1 - wx) + low[y1 * cols + x1] * wx
                out[row + x] = (top * (1 - wy) + bottom * wy).roundToInt().coerceIn(1, 255)
            }
        }
        return out
    }

    /** 直方图里累积到 [fraction] 处的灰度值。 */
    private fun percentile(histogram: IntArray, total: Int, fraction: Double): Int {
        val target = (total * fraction).roundToInt()
        var cumulative = 0
        for (i in 0 until 256) {
            cumulative += histogram[i]
            if (cumulative >= target) return i
        }
        return 255
    }

    private fun distance(points: FloatArray, a: Int, b: Int): Float {
        val dx = points[a * 2] - points[b * 2]
        val dy = points[a * 2 + 1] - points[b * 2 + 1]
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun Float.floorInt(): Int = kotlin.math.floor(this).toInt()
}
