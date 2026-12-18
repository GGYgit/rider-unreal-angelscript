# AS 用法导航与 Rider 原生 C++ 声明导航

在 AngelScript Files 面板中，单击选中文件，左键双击文件行的缩进、图标、文件名或右侧空白均可打开文件或切换到已有标签页。双击最后一行下方的空白不会打开文件。

## 当前行为

- AS 的类、结构体、枚举、字段、局部变量、参数和 override 优先使用语言服务器返回的脚本声明位置。
- 在 AS 声明标识符上执行导航时查询使用位置：一个用法直接打开，多个用法显示 Rider 原生用法列表，没有用法时显示原生提示。在引用处执行同一操作仍跳到声明。Find Usages / Show Usages 沿用 LSP4IJ 已有的原生操作及结果窗口。
- 用法搜索基于 AS 语义索引，覆盖跨文件引用，过滤声明自身、重复位置及局部变量同名遮蔽。每次声明点击使用独立请求，避免其他文件编辑后的旧缓存，也不干扰 Find Usages 的请求；查询可取消，当前文件修改或光标移动后不执行过期跳转。
- 原生符号由 AS 语义数据库提供身份，经 Rider 的 solution RD 协议查询 C++ 符号索引。支持类、结构体、枚举及枚举值、字段、函数和命名空间；头文件不需要与类型同名。
- 显式原生函数名优先采用绑定数据库的 `unrealName`；属性访问根据读写分别选择 getter/setter。无法可靠区分的 C++ 重载保留候选，不任意选择第一个。
- Ctrl 悬停和目标展示只查询，不执行导航。Ctrl+左键、中键和键盘快捷键沿用 Rider 的 Go to Declaration 分发及用户现有键位配置，没有新增按键或鼠标监听。
- 前端异步查询支持取消、超时和编辑失效。已完成结果缓存最多 5 秒，未找到结果最多 1 秒；后端未就绪等临时失败允许立即重试。
- 设置中的 `Rider C++ (recommended)` 使用原生后端。旧序列化名称 `TEXT_SEARCH` 保留以兼容已有配置，运行路径不再使用正则头文件搜索。`Unreal (legacy)` 只在用户选择该模式并执行导航操作后发送 Unreal 跳转命令。

原生查询需要 AS 语义数据库包含对应绑定，以及 Rider 的 C++ 索引就绪。用法搜索范围为 AS；不包含跨语言 Rename、C++ 到 AS 的 Find Usages、Go to Implementation 或无前缀全局搜索。AS 同名重载和 override 的用法分组沿用上游语义服务。

## 命名空间与函数库

原生命名空间标记为 `namespace`，其中的函数标记为 `namespaceFunction`，保留脚本命名空间和显式原生函数名。AS 自己声明的命名空间及成员仍优先使用 AS 定义。

例如，默认规则下 `ExampleActor` 可以映射到 `UExampleActorStatics`。后端验证候选确实派生自 `UBlueprintFunctionLibrary`；函数目标还必须存在对应静态声明。多个有效函数库会保留为多个候选。普通 C++ 命名空间按原生名称查询，`FMath::Lerp` 等显式限定名称无需函数库别名映射。

当前使用默认命名规则：移除 `UBlueprint`、`UKismet` 前缀，以及 `BlueprintFunctionLibrary`、`BlueprintLibrary`、`FunctionLibrary`、`Statics`、`Library` 后缀，优先匹配较长项。只移除后缀时也处理类名的 `U` 前缀。自定义 `ScriptName` 命名空间和自定义前后缀配置尚未接入。

## LSP 与 Unreal 连接

语言服务器默认使用端口 `27099` 并在启动时尝试连接 Unreal。Rider 提供完整的 `UnrealAngelscript` 配置，并在每次 LSP 进入 `ServerStatus.started` 时重新发送配置，因此重启 LSP 后无需手动切换端口。项目生命周期内的 keep-alive lease 保持服务器运行；Unreal TCP 连接断开后的重连由上游服务器处理。

手工验证连接时，分别重启 Unreal 和 AngelScript LSP，确认不用修改端口即可恢复语义信息。不同端口仍通过插件设置配置。

## 源码与构建

- `scripts/lsp-cpp-navigation.ts` 从 AS 语义数据库构建原生身份；`scripts/bundle-lsp.js` 在 esbuild 打包前注入处理器。
- 打包脚本修正上游 parser 三处成员访问的写入标记；匹配数量变化时构建失败，要求检查上游变化。
- `scripts/lsp-references.ts` 保留上游语义引用搜索，补齐声明过滤、结果去重和取消处理；打包时补上局部变量声明作用域检查。Windows 工作区根路径比较忽略大小写，保留实际模块名，避免盘符大小写造成重复模块。
- `protocol/src/main/kotlin/model/rider/` 定义 RD 协议，并生成 Kotlin/C# 两端模型。
- C++ 后端使用 Rider 的符号缓存、声明位置和继承关系。`GetBases()` 的集合返回类型在 Rider 2025 与 2026 间不同，兼容层只在该调用处使用缓存反射，随后转换回强类型数组。

先按 [BUILDING.md](BUILDING.md) 安装依赖并创建 `gradle.properties`。在仓库根目录执行；Windows PowerShell 将 `./gradlew` 换成 `.\gradlew.bat`：

```sh
./gradlew buildLsp
npm test
./gradlew test --tests "com.scriptacus.riderunrealangelscript.navigation.*"
./gradlew buildPlugin -PpluginVersion=0.9.13
```

`buildLsp` 安装 npm 依赖；`npm test` 会先重新生成 LSP bundle，再执行元数据和模拟 Unreal 连接测试。

Windows 非 UTF-8 系统代码页下，Gradle 8.13 与 JBR 21 的 worker 参数文件可能把非 ASCII classpath 路径解码错误，表现为编译成功后找不到测试类。请使用 ASCII 路径的源码目录和 Gradle 缓存运行相同标准测试，详见 [构建排错说明](BUILDING.md#troubleshooting)。

真实 RD→C++ 测试需要独立 Rider 实例，夹具和运行说明见 [src/test/native-navigation/README.md](src/test/native-navigation/README.md)。测试探针不属于生产插件，不能加入发布 ZIP。

## 验证范围

标准 Gradle focused test 在当前源码的 ASCII 路径副本通过全部 24 项导航测试，保留了代码生成、编译、插桩和标准测试任务。72 项 Node 测试覆盖原生身份及 AS 跨文件引用、声明过滤、同名遮蔽、取消和跨文件修改刷新。此前独立 Rider 2026.2.1 的 30 项真实 RD→C++ 精确定位检查覆盖字段、共享头文件结构体、枚举、重载、函数库映射、间接继承、排除无效候选及 CRLF 偏移等情况；测试示例使用合成类型。

上述结果不代表全量 `test testDotNet` 套件已通过。真实 Ctrl+左键、中键及前进/后退尚未完成 UI 自动化验收；纯查询和导航目标单测不能替代鼠标操作验收。
