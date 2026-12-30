# 热更模块（DEX 包）直接按类名/方法名调用底座共享 API，这些类名、字段和方法名不能混淆或裁剪。
-keep class com.lbzz.guard.plugin.** { *; }
-keep class com.lbzz.guard.components.** { *; }
# 模块自己的 Compose 代码直接引用 Compose 运行时/基础库/材料库的公开 API，保留整套 ABI。
-keep class androidx.compose.** { *; }
# 接口文档模块直接用 BackHandler。
-keep class androidx.activity.compose.** { *; }
# 模块里的协程代码直接调用协程库公开 API。
-keep class kotlinx.coroutines.** { *; }
# 模块 DEX 直接引用 Kotlin 标准库（Intrinsics、Unit、Pair、Result、函数类型、协程 Continuation 等），不能混淆/裁掉。
-keep class kotlin.** { *; }

# 保留反射与异常调试需要的基本属性。
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*, Exceptions, SourceFile, LineNumberTable

# 底座自己通过反射加载热更模块入口类（外部 DEX 的类不在本 APK，不参与 R8），保留入口契约。
-keep interface com.lbzz.guard.plugin.FangcunModule { *; }
