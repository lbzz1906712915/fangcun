package com.lbzz.componentlibrary.ocr

/**
 * 排查用：几何处理的一行自述，只写 ASCII——它会被拼进导出 PNG 的文件名，
 * 拿到文件名就能知道「手机跑的是哪一版、转平那一步是跑了还是被门槛挡掉了、量到多大倾角」。
 *
 * 定位完连同 DocImage 里的三处写入一起删，不留产品痕迹。
 */
internal object DocDiag {

    /** 默认值刻意写成 lev_none：说明转平那一步根本没被调用。 */
    @Volatile
    var text: String = "lev_none"
}
