# Reading NG 真实页面组件验收清单

本文档以当前已经投入使用的 Reading NG UI 为唯一视觉基准。组件不在独立 Catalog 中重新设计，
而是从真实页面提取、复刻并在原业务场景中验收。

## 同类界面对照检查

先查[参考页面与公共组件](READING_NG_UI_STYLE.md#设计前先选参考页面)。以下检查用于新增、重做和评审，旧页面的历史验收记录不自动覆盖后来新增的状态。

整体 UI 规范优化要沿入口走一遍打开、操作和返回。把实测中遇到的同类偏差一并修正，并复核受影响的共同入口。重点对照悬浮栏返回尖括号和田字菜单、日期与开关的字号、空态文字、长名称、按钮底色及遮罩点击范围。保留原业务时机、权限和数据范围。

| 步骤 | 必须留下的证据 | 退回示例 |
| --- | --- | --- |
| 1 选参照 | 相同任务的真实页面、对应状态、调用函数、公共组件和具名变体 | 只给效果图，或只写“使用 NG 组件” |
| 2 核实外观 | 读宿主与组件默认值，再查调用方覆盖。记图标资源、可见尺寸和操作槽，字号/行高/字重，文字起点、圆角与材质角色 | 用行尾三点代替页级田字，或把 View 的 24sp 标题套到所有弹窗 |
| 3 对照同一动作 | 列出所有相关入口。把同一状态放到同宽截图上，分清页面操作、对象操作、选择、提交和最终确认 | 两处调用同一弹窗但标题字重不同，或全选比保存更醒目 |
| 4 覆盖边界 | 空、单项、长名称、禁用、已选、失败和危险操作。用当前常用宽度及窄屏核对系统字体、自定义字体、大字号、浅深主题和复杂壁纸 | 只看默认数据，单靠颜色表达选中，文字截断后无法区分同名项 |
| 5 保留行为 | 逐个核对返回、取消、重复打开、保存、焦点和无障碍名称。记录哪些只读了代码、哪些实际操作过 | 根据静态图判定点击区域、读屏、动画、持久化或业务准确性 |
| 6 改变可用高度 | 新增和调整 UI 都要同宽对照长屏与短屏。记录窗口尺寸、密度、字号和可用高度，覆盖内容能放下与超出可用高度两种状态 | 只测长屏模拟器，或仅缩放截图 |

动态抽屉还要逐帧检查展开与收起。参考[翻页设置窗口回归测试](../app/src/test/java/io/legado/app/ui/book/read/config/ReadDrawerWindowTest.kt)。

- [ ] 同宽实测可用 372 × 827 dp 和 372 × 640 dp 两档。用例应跨过内容刚好放不下的高度，必要时再缩短窗口或放大字号。检查系统栏、横屏与键盘避让。
- [ ] 长屏录下展开、收起和连续操作。对照抽屉标题及展开项下方的同一行，排除瞬间反向跳动。仅有起止两帧不足以验收。
- [ ] 短屏展开多项，核对标题、滑块和末项。验证滚动到底可点、收起后滚动范围正确，面板内点击、点外部、下拉和返回各只触发一次预期操作。

**居中动态编辑窗与选择列表**　分别在 372×827dp、372×640dp 和大字号下，从真实入口打开短表单及首屏超长表单。连续滑动到末项再返回；逐帧比较实际面板四边、标题、取消／保存的坐标，不能只比较最终截图。键盘出现、收起及窗口改变时允许随真实可用空间重排，但收起后恢复原视口；滚动自身不可改变高度。检查外点取消、未保存退出及内部空白点击。专项测试覆盖首次视口、临时高度收缩与恢复、列表长行和末项可达；本地 UI 门禁拦截以波动测量约束初始化滚动页高的典型写法，不代替实机验收。

**居中弹窗的展开过程**　参照[试读入架回归测试](../app/src/test/java/io/legado/app/ui/book/group/TrialShelfDialogTest.kt)。先确认实际窗口和内容组件，分别覆盖阅读、漫画和有声书。用两行书名、空分组、单组和超过五组的数据，连续展开、收起再展开，逐帧检查外框、标题、触发行与两侧按钮。首个布局帧应直接到达目标位置，不能反向回跳或停在半行。滚动到末项、勾选再折叠，检查重开选择、点面板空白、外点、返回、拒绝和确认各自的结果。

**实机录屏与恢复**

- [ ] 修改弹窗、抽屉或共用测量逻辑前，列出所有实际入口和不同的窗口宿主。列出能从页面走通的操作和需要测试数据的状态。用户保留手测、指定只安装或设备正在使用时遵守操作边界，缺少实机证据的项目写明待验收。
- [ ] 记录设备序列号、安装包版本和校验值，以及物理尺寸、已有尺寸覆盖、密度、旋转锁、方向、字号和前台页面。需要临时输入法时先记录原输入法及启用状态。保存原值后再改动，预先安排失败时的恢复步骤。
- [ ] 优先测实际手机更容易遇到的短竖屏。常规在同一安装包上覆盖四档。长屏约 372×827dp，短屏约 372×640dp，横屏真实旋转并核对宽大于高，大字号将系统字号调到至少 1.3 倍。逐档回读系统配置和应用收到的实际尺寸。不要用缩放截图、离线模拟尺寸或单一设备配置充抵。
- [ ] 每个受影响弹窗在每档都录下打开、展开与收起、滚动和关闭。包含加载态、空态或动态数据的列表要录下切换过程。长列表必须滑到实际末项再回到首项，不能只按固定次数滑动。输入窗要在键盘实际占用高度大于零时检查输入区、末项和操作按钮，收起键盘后回到原边界。横屏空间紧张时再测横屏大字号。
- [ ] 逐帧对照面板边界、标题、按钮和同一个参照行。区分系统入场、主动变更、键盘避让和静止后反向跳动。键盘打开和关闭要分开检查，重点看跨过一行高度时标题是否反向回跳。核对录制与解码帧数、帧序和时间戳，标明漏帧或不可判定的区间并补录。发现异常后修复，用最终安装包重录受影响的测试组合。
- [ ] 正常完成、失败和中断都恢复原设置，保留原先已有的覆盖值。核对尺寸、密度、旋转、方向、字号、输入法及前台，移除本次临时组件和测试数据。录屏、逐帧结果、恢复记录留在本地 `.agent/visual-drafts/<feature>/<YYYY-MM>/`。分别报告代码、离线测试、安装、实机结果和用户视觉验收。

**实机证据校验**　报告实机通过前，在仓库根目录用 Windows PowerShell 运行 `python -B -X utf8 scripts/check_dialog_device.py <本地验收.json> --apk <最终安装包> --ffmpeg <ffmpeg.exe>`。检查器重新解码每段视频，核对分辨率、逐帧记录、覆盖清单、键盘、安装包和恢复结果。它不能判断清单之外的遗漏或代替逐帧看画面。测试工作流仅运行检查器自身的用例，不上传设备资料。

- 本地 JSON 记录设备 `serial`、测试前后同名设置对象 `before`、`after`（字段见[检查器](../scripts/check_dialog_device.py)的 `SETTINGS`）、场景名数组 `cases`、其中需键盘的 `imeCases` 和各档 `runs`。先按调用链确定场景清单，不能用录到的文件反推清单。
- `runs` 至少含 `long`、`short`、`land`、`large`。各档记录 `apkSha256`、`widthPx`、`heightPx`、应用回读的 `widthDp`、`heightDp`、`fontScale`、`rotation` 及按场景名索引的 `clips`。
- 每段记录相对路径 `video`、`frames`、录制帧数 `encodedFrames` 和复核结果 `reviewed`。输入窗另记 `imeHeightPx`、`imeRestored`。逐帧 CSV 至少有从零连续的 `frame`、原始时间戳秒数 `pts` 和判定 `status`。用 `stable`、`action`、`system`、`background` 区分稳定布局、主动切换、系统过渡和弹窗外画面。未解释的异常不能标通过。
- 用户明确只验短竖屏时，在上述命令追加 `--short-portrait`，用 `short` 记录不高于 640dp 的竖屏，按需要增加更短尺寸和 `shortlarge`。仍须逐窗录屏、逐帧检查、核对最终包与恢复设置，仅报告实际测过的范围。

本机提交检查和测试工作流共用[弹窗高度动画检查](../scripts/check_dialog_motion.py)。WSL 仓库根目录运行 `python3 scripts/test_dialog_motion.py` 验证规则，运行 `python3 scripts/check_dialog_motion.py` 检查当前源码。规则检查常见窗口、同文件内容函数、已知公共展开行和首屏高度回写。用[选择列表测试](../app/src/test/java/io/legado/app/ui/design/components/compose/NgCompactEditorDialogTest.kt)核对换行后末项刚好放下与刚好放不下的首帧。跨文件自定义组件、运行时窗口约束和实际动画仍需沿入口复核。

**弹窗按钮**　从列表进入编辑时，两层都要对照。日间可用的描边按钮在松手后检查白底、1dp 描边和主题色文字，可在描边和文字之间取色。分别核对夜间、按下和禁用态。留意「测试」「全部书源」等额外操作以及窄屏分行布局。

**长内容与条件动作**　检查日志、代码、正文和错误提示能滚到末行。远程书籍分别核对「仅下载」和「入架/更新」。阅读预设有多个候选时，未选择不可替换。许可、退出、上传、导入等窗口分别记录取消按钮、系统返回与点外部的结果。阅读窗口和全局页面各核一次配色。

**记录格式**　每个入口一行，结论填写「符合」「有差异」「待确认」或「未测」，并说明证据层级。发现差异先找同类页面。已确认的专门设计单独列出，尚未确认的调整保留为候选。

| 入口与状态 | 参照页与证据 | 组件、变体与覆盖值 | 实际差异与影响 | 回归动作 | 结论 |
| --- | --- | --- | --- | --- | --- |
| 示例 · 分镜长章名 | 朗读设置悬浮栏，另有分镜减重要求 | `NgFloatingTitleToolbar`，17/21sp，400，详情圆角 8dp | 保留专门设计，返回位置仍跟设置页对齐 | 长标题、刷新、窄屏统计与返回 | 源码符合，实机另验 |

### 字重对照

用「我的」菜单的 400 标题与 400 摘要校准普通文字，短分组名和统计主数字单列。按[文字用途](READING_NG_UI_STYLE.md#按文字用途选择字重)记录每个入口的实际字号、行高、字重，以及字重来自公用样式、调用方还是继承。相同代码值与相同视觉效果分开验证。

- [ ] **固定条件**　同一设备、宽度、主题、字号和数据，只切字重。先比系统字体，再用自定义字体复核。保留原始截图，注明试排、源码核对或设备实测。
- [ ] **组件标题**　今日书讯、听书小窗、阅读足迹、阅读日历共用 `homeWidgetHeaderTitleStyle` 的 400 字重。核对大、小组件、编辑与预览。带装饰的书讯要同时验证标题测宽、更新时间和刷新按钮。
- [ ] **同一书名**　对照封面下方、足迹明细与播放中的小窗。分别覆盖短名、中文长名、中英混排、普通样式和带装饰的皮肤。检查书名与两种发音人列表都取 `NgTheme.typography.contentNameWeight`。空状态另外核对，不拿占位标题代替实际书名。
- [ ] **管理卡与普通名称**　对照普通书架 16/19、管理页 15/18 与管理列表 16/19 的名称，均为 400。检查普通、提供商、长摘要、紧凑单行和双列矩阵。检查 Material 的 500 默认值、局部文字片段和调用方显式覆盖，图标字单列。
- [ ] **大字号**　至少对照默认字号与放大后的窄屏。关注卡片最后一行、标签、拖动柄、开关和尾部菜单。书源管理同测四个标签与前 3 字相同、第 4 字不同的两个名称。管理卡同时放长名称和多枚状态，逐项确认可读。分组与订阅源核对单行高度、外层可滚范围及不同高度的行双向换位是否跟手。可参考 [排版回归测试](../app/src/test/java/io/legado/app/ui/design/components/compose/NgContentTypographyTest.kt)。
- [ ] **数量和批量操作**　对照 375dp 默认字号与 320dp 放大场景，核对 0、1、四位数量和单位，全选、反选、更多以及导入主按钮均可辨认。检查单行和双行时的点击、禁用状态、菜单尖角及试听条避让。可参考[底栏回归测试](../app/src/test/java/io/legado/app/ui/design/components/compose/NgSelectionActionRowTest.kt)。
- [ ] **拖动和刷新**　首行完整可见和部分滚出时都要分多步上下拖动，松手只提交一次。书源同地址、同名称、同分组更新能力后，普通与分组视图的标签、配置和编辑入口都应使用新对象。搜索定位气泡在低高度窗口中也要看清命中数。
- [ ] **不挤占内容**　书讯测量与显示共用 `nameStyle`，足迹列宽与显示共用 `bookStyle`。验证省略、日期列、数字和单位换行，避免改了文字却仍用旧字重算宽度。核对大字号、窄屏及重开后的组件高度。
- [ ] **跨页复核**　名称在引擎详情、选声抽屉中同屏对照。强调数字与单位、今天与普通日期、选中与未选中分别看。不得全局替换 `Bold` 或修改阅读正文字重偏好。

## 基准来源

- 样式：`app/src/main/res/values/ng_ui_styles.xml`
- Token：`app/src/main/res/values/ng_ui_tokens.xml`
- 动态强调色组件：`AccentBgTextView`、`AccentStrokeTextView`、`ThemeSwitch`
- 透明分组：`NgGlassLayout`
- 页面背景：`BaseActivity` 与当前 `ThemeConfig` 背景图片链路
- 图标、卡片和专用状态：现有 `ng_bg_*` drawable 与真实页面绑定代码

Compose 组件必须匹配这些已经调好的颜色、透明度、尺寸、字号、圆角、图标和交互状态。
Material 3 只作为 Compose 实现底层，不能把 Material 默认外观当作新的设计稿。

## 当前已通过的真实页面切片

2026-07-30，AI 设置／Provider 试点完成第一轮真机验收。以下结果可以作为后续页面的复用起点：

| 状态 | 组件／规则 | 已验收内容 | 下一次复验场景 |
| --- | --- | --- | --- |
| 已通过；TTS 详情待复验 | `NgSearchBar` | Provider、模型和模型选择抽屉统一为 44dp 搜索框，搜索／清除可交互；TTS 引擎详情发音人页已接入同一组件 | TTS 详情的名称搜索、过滤联动和空／加载状态 |
| 已通过 | `NgSecondaryButtonView` | 白色高不透明背景、主题强调色文字和 1dp 描边 | 朗读设置次操作、通用表单操作区 |
| 已通过 | `NgFloatingTabBar` | 48dp 等宽悬浮栏；配置／模型使用独立 24dp 图标并真正居中 | 角色池或另一详情页的同级分区 |
| 已通过 | `NgMenuPopup`／`NgActionPopup` | Provider 新增类型使用 18dp 圆角、44dp 行高菜单 | 其它标题栏新增／更多菜单 |
| 已通过（选择抽屉） | `NgLongListBottomSheet` | AI 模型、发音人和 TTS 引擎共用透明承载层与无描边白色搜索／过滤卡片；语言／性别未选中项使用白色承载面，选中项保留语义色 | 下一类长列表抽屉；内容卡片仍按业务另行验收 |
| 已通过 | 强调色规则 | 小节标题、按钮、选中 Tab 使用当前主题原始强调色 | 暖色、竹影、雾霭逐页复验 |
| 已通过 | 图标策略 | 不限定单一图标库；Provider Logo 保留，通用图标统一尺寸／视口／语义 | 持续筛选重复和不协调图标 |
| 已通过 | 文案规则 | 删除用户无需了解的内部调用说明；常规功能不添加大段解释 | 后续 AI、MCP 和调试设置页 |
| 已通过 | `TitleBar` 标题间距 | 返回触控区域保持不变，公共 Toolbar 的导航内容 inset 与额外标题前距统一为 0dp | AI 设置、AI 助理、AI 净化、AI 听书 |
| 已通过 | 思考深度选择弹窗 | 删除入口用途和互不影响说明，只保留标题、图标、当前值与档位 | 后续新增档位入口继续保持同样的信息密度 |
| 已通过（AI 设置） | `NgSettingsItemView` | 六项真实设置卡片的 64dp 高度、36dp 图标、16/13sp 文案、动态摘要、Chevron／Switch、整行点击和导航行为 | 朗读设置菜单复验同一组件；`Value`／`Custom` 另行验收 |
| 已通过（朗读设置） | `NgSettingsItemView` | 三项 Chevron 导航、两个静态摘要、一个异步动态引擎摘要及入口行为 | 校准 Compose 实现；`Value`／`Custom` 另行验收 |
| 已通过（AI Compose） | Compose `NgSettingsItem`／`NgSettingsGroup`／`NgSettingsIcon` | 一个页面级 ComposeView、六项 View 基线复刻、动态摘要、导航、SwitchCompat 内部桥接 | 朗读设置复验同一 Settings Pattern |
| 历史记录（朗读 Compose） | Compose Settings Pattern | 此处三项入口仅是早期版式，基础设置行的验收不覆盖按书选择引擎和发音人的流程 | 按下方朗读设置用例重新核对 |
| 待真机复验（封面设置 Compose） | Compose Settings Pattern | 单个透明 ComposeView、通用／日间／夜间三组设置、Chevron、Switch、禁用依赖和图片操作回调 | 日夜封面选择／替换／删除、作者禁用态和背景连续性 |

“已通过”表示该组件在当前真实页面可继续复用，不表示相关组件族已经全 App 迁移完成。尤其是通用 SettingsItem、卡片、Tag、Dialog、图片、完整 Compose 页面和主题系统仍处于待验收状态。

## 组件清单

| 优先级 | 组件族 | 必须覆盖的变体 | 当前真实参考页面 | 主要基准资源 | 验收重点 |
| --- | --- | --- | --- | --- | --- |
| P0 | 页面骨架 | 传统标题、悬浮标题、搜索、透明根布局、滚动与系统栏 | 设置、朗读引擎、书籍详情 | `ConfigActivity`、`NgFloatingTitleToolbar`、`NgFloatingSearchToolbar`、原 `TitleBar` | 一个宿主画栏、避让一次。按原组件比返回与标题起点，验证返回栈和页面切换后标题恢复 |
| P0 | 设置分组 | 分组标题、单组、多组、组内间隔 | AI 设置、朗读设置 | `NgSettingsSectionLabel`、`NgSettingsGroup` | Compose 图标设置行各自承载，默认组内距 6dp，组上下各 8dp。逐项套组会多出间距，核对长列表每一对相邻行 |
| P0 | 设置项 `NgSettingsItem` | Chevron、Switch、Value、Custom、禁用、长摘要 | AI 设置、朗读设置、“我的” | `NgSettingsItem`、原 `NgSettingsItemView` | 图标设置项圆角 18dp、最小高 64dp。核对摘要变化、空摘要无占位、整行与尾控件只触发一次。Value 和 Custom 另验 |
| P0 | 设置图标 `NgSettingsIcon` | 图片图标、文字图标、无图标 | AI 设置菜单、朗读设置菜单、“我的” | `Ng.SettingsIconImage`、`Ng.SettingsIcon`、`ng_bg_settings_icon` | 36dp 图标容器、7dp 内边距、同一图标家族和动态强调色；不允许大小跳变 |
| P0 | 按钮 `NgButton` | Primary、Secondary、Dialog Primary、Dialog Secondary、Disabled、Danger | Provider 详情、Skill、AI 净化确认、角色编辑 | `NgSecondaryButtonView`、`BookInfoActionButton`、Compose `NgActionBarButton`、`Ng.SmallButton.*`、`Ng.DialogButton.*` | 已通过 View Secondary；Compose 图文操作栏按钮已在主题背景抽屉进入 Trial，复刻 42dp／图标／描边基线，其余 Variant 继续逐页验收 |
| P0 | 图标按钮 | 普通、强调、危险、禁用、图片上操作 | 悬浮标题栏、播放器、书籍详情、角色页 | 按宿主查 `NgFloatingToolbarActionButton`、`NgLongDrawerHeader` 等实际调用 | 分开记录图形、布局槽、实际可点击范围及是否重叠。大触控栏与标准栏分开验。图标提供无障碍名称 |
| P0 | 管理卡与选项卡 | 列表、已选、禁用、标签、尾部动作 | 提供商、模型、朗读引擎、发音人、书源与替换规则 | `NgManagementListCard`、`TtsVoiceSelectionCard` 及原 View 样式 | 内容对齐、选中可辨。区分管理卡日夜资源和抽屉内的自适应卡色，不能仅凭白色截图判定材质 |
| P0 | 搜索 `NgSearchBar` | 页面、BottomSheet、清除、IME Search | Provider、模型列表、模型选择抽屉、TTS 引擎详情 | `NgSearchBar`、`Ng.SearchPill` | 已通过 44dp 高度、15sp、统一图标／清除／焦点；TTS 详情只按显示名称搜索，待真机复验过滤联动和状态 |
| P0 | 页面菜单 | 悬浮标题、悬浮搜索、传统工具栏 | 朗读引擎、提供商、备份与恢复 | `NgFloatingToolbarActionButton`、`NgExpandableActionMenu`，旧工具栏查 `NgMenuPopup` | 悬浮菜单一项也用 `ic_grid_menu`。逐项核对[锚点、方向与几何](READING_NG_UI_STYLE.md#悬浮顶栏与田字菜单) |
| P0 | 底部切换 `NgFloatingTabBar` | 两项纯图标、可选图文、选中、无障碍 | Provider 配置／模型 | `NgFloatingTabBar`、`ng_bg_character_tabs` | 已通过 48dp 等宽栏、独立 24dp 图标物理居中和主题强调色选中态 |
| P1 | 输入 `NgTextField` | Outlined、Compact、密码、错误、只读 | TTS 引擎配置、AI 模型编辑、角色编辑 | `Ng.OutlinedField*` | 56/34dp 与当前一致；焦点、键盘、错误和长文本不改变布局 |
| P1 | 选择控件 `NgSelectionControl` | Switch、Spinner、Segmented、Slider、Checkbox、Radio、FilterChip、ChoiceCard | AI 配置、TTS 参数、角色编辑、朗读模式、长列表筛选、导出格式 | `ThemeSwitch`、`Ng.Spinner*`、`Ng.Segmented*`、Compose `NgSlider`、`NgFilterChipGroup`、`NgChoiceCard` | `NgSlider` 已在主题背景虚化与字体缩放进入 Trial；`NgFilterChipGroup` 已在批量换源抽屉进入 Trial，覆盖 WRAP 与固定 70dp 双排横向轨道、空选即全部、多选和长名称省略；`NgChoiceCard` 已在书架管理导出格式进入 Trial，仍需真机验收横向滑动、互斥反馈与日夜主题 |
| P1 | 标签与状态 `NgTag/Badge` | Info、Success、Warning、Error、Neutral、性别、语言 | AI Provider/Prompt、TTS 引擎与发音人、角色与发音人 | `Ng.Tag.*`、TTS 专用 `ng_bg_tts_*tag` | 24dp 高度、12sp 文案、颜色只表达状态；长标签不能挤压主标题 |
| P1 | 弹窗 `NgDialogPanel` | 短确认、输入、选择、参数、长内容 | 朗读引擎、角色、分镜及导入冲突 | 先查[弹窗任务表](READING_NG_UI_STYLE.md#弹窗任务表)，再查窗口宿主 | 记录标题对齐、行高和实际字重、内外圆角、间距、按钮类型、危险态与保存时机 |
| P1 | BottomSheet | 设置列表、单选、滑杆、长列表 | 发音人、模型、朗读模式、章节目录 | `NgBottomDrawerSurface`、`NgLongDrawerHeader` 或既有 `NgLongListBottomSheet` | 检查用户抽屉外观生效、标题操作、透明筛选层、滚动选中态及底部安全区。旧外壳的 28dp 不覆盖用户设置 |
| P1 | 图片 `NgImage` | 封面、头像、图标、占位、失败、加载、图片上操作 | 书籍详情、搜索结果、书架、角色页、听书播放器 | 现有封面 ImageView、`ng_bg_read_aloud_player_cover` | 固定比例、裁切、圆角、占位与失败态统一；图片加载不得造成列表跳动 |
| P2 | 页面状态 `NgContentState` | Loading、Empty、Error、Retry、Progress | 书源调试、网络日志、AI 模型加载、TTS 发音人加载 | `StepLoadingView`、现有空态与错误提示 | 状态转换可见但不闪烁；重试真实可用；错误文案短且不暴露内部协议 |
| P2 | 高密度工具卡 `NgDiagnosticCard` | 时间线、阶段、日志、代码、网络状态 | 书源调试页、网络日志、应用日志、代码查看 | 调试页阶段卡片、`NgDialogPanel` 日志/代码外壳 | 高信息密度下仍能快速定位；状态色、等宽内容、复制和整卡点击保持 |
| P2 | 媒体控制 `NgMediaControl` | 主播放、上一段/下一段、进度、倍率、引擎/发音人、Quick Action | 听书播放器、全局 Mini Player | `activity_read_aloud_player.xml` 与 `ng_bg_read_aloud_*` | 不重新设计播放器；保持当前按钮尺寸、层级、背景、状态反馈和播放性能 |
| P2 | 页面 Pattern | Settings、Management、Editor、Detail、SelectionMode | AI/TTS 设置、书源管理、角色编辑、书籍详情、批量选择 | 上述稳定组件组合 | 组件稳定后再抽 Pattern；Pattern 只统一布局，不改变业务数据流和导航 |

### `NgSlider` Trial 约束

- `CONTINUOUS` 使用听书进度条同款 6dp 低矮胶囊轨道、强调色已选区与外圈圆形滑块，不显示刻度。
- `DISCRETE` 使用 10dp 胶囊轨道并保留同款圆形滑块，增加圆点刻度和档位吸附；禁止复刻 MD3 的块状轨道、竖直分隔滑块或其它独立外观。
- 背景虚化 0～25 使用离散外观，展示全部整数刻度并按整数吸附；刻度仍沿用 NG 圆点，不改成 MD3 块状分段。
- 字体缩放直接展示 0.8～1.6 倍的九个用户档位，不得把内部持久化的 8～16 十分位整数暴露给用户；拖动只更新抽屉草稿，保存后才重建界面。
- 组件只负责数值、触控、禁用态与无障碍语义；业务是否即时保存、延迟预览或提交后生效由页面状态决定。

## 真实页面验收顺序

### 1. AI 设置菜单

文件：`fragment_ai_config_menu.xml`、`AiConfigMenuFragment.kt`。

首批收口：页面骨架、分组标题、玻璃分组、设置项、图片图标、Chevron、Switch。
这是已有 NG grouped-list 的最小完整页面，适合作为第一张 Compose 页面，不需要重新决定视觉。

六个条目的 View 组件和单个页面级 `ComposeView` 整页迁移均已通过真机验收；Fragment 继续负责摘要、配置和导航，Compose 负责渲染与事件回传。

### 2. 朗读设置菜单

现行入口为 `ConfigActivity.kt`、`ReadAloudConfigFragment.kt`、`ReadAloudConfigScreen.kt`。书内配音见 `ReadAloudOperationSheets.kt`、`ReadAloudVoiceActions.kt` 和 `BookCharacterTtsScreen.kt`。

旧版三个入口的验收只覆盖当时页面。下列任务需要用当前朗读功能复核，条目描述检查目标，不代表功能已经改完。

| 入口 | 对照物 | 通过条件 |
| --- | --- | --- |
| 朗读设置 → 默认配音 | `ReadAloudConfigEntry` → `NgSettingsItem` | 一级保留单人朗读和多人朗读。单人直接选音，多人进入二级设置。全局摘要显示实际选择 |
| 多人朗读 | `MultiReadAloudConfigScreen` → `NgSettingsGroup` | 朗读引擎和默认旁白独立。校验选择、取消、恢复默认和返回一级后的摘要 |
| 听书 → 朗读模式 | `ModeMainContent` → `ListeningSettingsGroup` | 单人只显示模式卡，主界面选发音人。多人配音区仅有朗读引擎，保留分阶段配音、心声音效和分镜结果 |
| 朗读引擎 → 选引擎 | `TtsEngineSelectionSheet` → `NgLongDrawerHeader`、`NgManagementListCard` | 搜索、刷新、选择与恢复默认可达。仅改变自动配音来源，保留手选角色与独立旁白 |
| 角色朗读 → 旁白 | `NarratorCard` → `CharacterCardRow` | 旁白始终置顶，空角色列表也能选择。旁白不参与角色多选或删除。书内恢复默认后随全局设置 |
| 普通确认、未保存退出、单行输入和专用编辑窗的标题 | `NgActionDialogTitle`，参照订阅源删除、继续编辑、导入书单 | 同宽对照 18/24sp、400、居中。普通确认和输入可换行，四个专用编辑窗单行省略。核对正文、输入区和按钮未跟随标题改动 |
| 单行命名、链接、数字与密码 | `NgActionDialogWindow`、`NgInputDialogContent`，书源分组、备份、规则导入 | 看同宽下的居中常规标题、左对齐输入线与报错。分别试原值、修改、空值、重名、输入法提交、候选回填、取消重开和返回。禁用提交时仍可按业务要求取消 |
| 多行或带专用操作的编辑弹窗 | `NgEditorDialog`、`NgActionDialogTitle` | 核对单个确认占一行、双按钮等宽、三按钮完整显示。保留原正文、额外动作、键盘行为及禁用条件。分别验证 Hosts 多行编辑、重复模型、导入书单选择文件。编辑章节标题时检查单行下划线、长章名、空值提示与返回不保存 |
| 新建、重命名、删除、变更影响 | `NgInputDialogContent`、`TtsImportUrlDialogContent`、`NgConfirmationDialog`、`NgDiscardChangesDialog`、`TtsImportConflictDialogContent` | 分清短输入、简短确认、需要审阅的多项后果。重名、空名、键盘、长清单、取消无写入与确认仅一次分别验证 |
| 全局与本书选声、角色固定 | `TtsVoiceSelectionSheet`、`TtsVoiceSelectionDrawerContent`、`BookCharacterVoice.kt` | 名称在详情和抽屉同屏比字重。引擎标签可点可滑，点声音直接选用，试听不改变选择。检查搜索、筛选、已选定位、旁白代读与恢复自动 |
| 播放器与分镜 | `ReadAloudOperationSheets.kt`、`BookStoryboardDetailHeader.kt`、`BookStoryboardCacheScreen.kt` | 本书设置不改全局，单独检查直接刷新、长标题、列表与详情原有圆角、窄屏两组统计及心声标记 |

可在 **WSL 的仓库根目录**运行下列只读命令找出实际调用和覆盖值。按函数上下文判定，匹配次数不作分数。

```bash
ui=app/src/main/java/io/legado/app/ui
ng="$ui/design/components/compose"
rg -n 'NgFloating(Title|Search)Toolbar|ic_grid_menu|SIDE_SLIDE' "$ui/config"/{ConfigActivity,TtsEngineListScreen,BackupConfigScreen,ReadAloudVoiceActions}.kt
rg -n 'titleFontWeight|FontWeight\.|NgDialogVariant\.|NgDialog\(|NgDialogPanel\(|NgMessageContent\(|NgPanelButtons\(|NgDialogTextActionButton\(' "$ng"/{NgDialog,NgDialogPanel,NgActionDialog,NgLongDrawerHeader,NgSettingsItem}.kt "$ui/config"/{ConfigChoiceDialog,TtsEngineDialogs,TtsEngineSelectionSheet,TtsEngineVoiceListScreen,TtsVoiceSelectionDrawer}.kt
rg -n 'Ng(Dialog|Button)|titleFontWeight|cornerRadius' "$ui/book/character"/{BookCharacterTtsScreen,BookStoryboardConfirmationDialog,BookStoryboardDetailHeader,BookStoryboardCacheScreen}.kt "$ui/book/read/aloud/ReadAloudOperationSheets.kt"
```

已有 `TtsVoiceDrawerTabsTest`、`TtsVoiceDrawerPositionTest` 和 `BookStoryboardDetailScreenTest` 可核对草稿、横滑、定位与窄屏回归的覆盖范围。仅阅读测试不算运行通过。

### 2.1 封面设置菜单

文件：`fragment_cover_config.xml`、`CoverConfigFragment.kt`、`CoverConfigScreen.kt`。

整页已使用单个透明 `ComposeView` 复用主题设置同款分组标题、半透明设置卡、Chevron 与 Switch；原 Preference XML 已删除。日夜默认封面的文件选择／替换／删除、作者依赖书名和封面缓存刷新保持原业务边界，等待真机复验后再把该 Pattern 扩到下一张设置页。

### 3. AI Provider / Prompt / 模型列表

文件：`fragment_ai_config.xml`、`item_ai_provider.xml`、`item_ai_prompt.xml`、`item_ai_model.xml`。

第一轮已收口搜索、Provider 新增菜单、详情页底部配置／模型切换、次按钮和模型选择 BottomSheet 外壳；这些结论已写入 `READING_NG_UI_STYLE.md`。

卡片、状态标签、列表选择态和图标细节仍继续按真实页面验收。列表整体迁移时再使用 Compose，不在 RecyclerView item 内逐个嵌入 `ComposeView`。

### 4. TTS 引擎配置

现行 Compose 路径查 `TtsEngineConfigFragment.kt`、`TtsEngineListScreen.kt`、`TtsEngineConfigScreen.kt`、`TtsEngineVoiceListScreen.kt` 和 `TtsVoiceParamsDialog.kt`。

收口输入框、紧凑输入、Spinner、Switch、滑杆、按钮、筛选、发音人标签和试听状态。

### 5. AI 净化与通用弹窗

文件：`dialog_ai_purify_confirm.xml`、`dialog_ai_purify_custom_range.xml`、
`TtsEngineDialogs.kt` 中的 `TtsImportConflictDialogContent`、日志/代码类 `NgDialogPanel`。

收口弹窗外壳、内容区、状态块、主次按钮、危险操作、长内容、复制与键盘行为。

### 6. 角色与书籍详情

文件：`activity_book_character_tts.xml`、`activity_book_character_edit.xml`、`activity_book_info.xml`。

收口 Tabs、角色卡、封面/头像、标签、编辑表单和详情卡片。

### 7. 听书播放器

文件：`activity_read_aloud_player.xml`、`dialog_read_aloud_*_sheet.xml`。

播放器属于组合组件和性能敏感页面，等基础按钮、图片、Sheet、Slider 和设置项稳定后再迁移，
不得把它作为第一批基础组件试验场。

### 8. 调试、日志与高密度页面

文件：书源调试、网络日志、应用日志和代码查看相关 Activity/Dialog/item。

最后验证高密度信息、Loading、错误、复制、长文本和列表性能，避免基础视觉未稳定时重复返工。

## 每个页面的执行方法

1. 新增或重做先按上表确认同类页面。等价迁移以最后验收版本的真实页面和行为为基准，不用修改后的截图反向定标。
2. 只提取该页面实际使用的 `Ng*` 组件，不提前制造未使用的抽象组件。
3. Compose 实现读取同一运行时主题，但尺寸、颜色、Drawable 语义和状态以现有 NG 为准。
4. 以完整页面为单位替换，不在旧列表项中零散嵌入 `ComposeView`。
5. 人工验收当前主题背景、点击、开关、输入、返回、旋转、大字号和长文案。
6. 页面通过后才复用其组件迁移下一页；失败则回退该页面，不修改主题系统掩盖问题。

## 当前明确暂停

- Debug Catalog 不再作为视觉或交互验收门禁，也不继续扩展。
- 不从 Material 默认组件重新设计颜色、字号、按钮高度、圆角或背景。
- 不在组件和真实页面稳定前改 Theme V2、背景 Host 或主题包。
- 不因为 Compose 迁移改变现有导航、偏好、数据加载和业务行为。
