学通导航 0.1.93 更新内容

- 网页显示修补：马克思主义文库镜像站（marxists.org.cn 各镜像）整站页面被占位图平铺当背景、并带红色表格边框；现按图片像素内容识别占位图（不按文件名），自动去掉占位背景、隐藏占位图，红边框改成中性灰
- 全屏浏览与推特式浏览可以互切：全屏页右上角新增「推特式」按钮（打开底部盖板页）；推特式页的 ⋯ 菜单新增「全屏浏览」
- 资源嗅探重做：删掉只有提示的旧弹窗，改成底部嗅探条 → 底部资源列表弹层（类型徽标、文件名、来源域名，每行「下载」「复制」+ 顶部「全部下载」）；网页 video/audio/source 标签也一并扫描
- 嗅探到的资源点下载直接进下载中心：带 Referer、Cookie、User-Agent；m3u8 先解析清晰度（多档时弹选择），再走内置 HLS 下载
- 内置 HLS 下载器升级：支持 AES-128-CBC 加密（带显式 IV 与按序号推 IV）、6 路并发分片、分片失败重试 3 次、EXT-X-BYTERANGE、明确拒绝 SAMPLE-AES；master playlist 默认取最高码率
- 账号页删掉「站点与扩展」整块（站点登录页与其存储、JS 插件卡片都移除）；JS 插件入口移到工具页「扩展」分组，卡片显示已装数量
- 插件商店打开即可用：重写 ScriptCat 解析（按新版卡片结构取标题、简介、安装量、评分、更新时间，兼容老结构）；三平台并发搜索谁先回来先显示；商店加一排热门分类词（翻译、去广告、视频下载、网盘、阅读、学术、购物、工具）
- GM 接口补齐：GM_registerMenuCommand（返回 id）/ GM_unregisterMenuCommand / GM_notification / GM_openInTab / GM_setClipboard / GM_addValueChangeListener / GM_info / GM.* 别名；GM_getValue/SetValue 按 JSON 类型保真；GM_xmlhttpRequest 回调对象按油猴契约给出 responseText、response、statusText、readyState、finalUrl，非 2xx 也走 onload；支持 @require 依赖预取；注入时写插件日志（插件名 → 域名）
- 新增 JVM 单测：HLS 清晰度/分片/AES 解密/BYTERANGE、ScriptCat 新旧结构与安装量解析、站点修补匹配、origin 规则通配

学通导航 0.1.90 更新内容

- 去掉模块相关功能（ModuleRunner、公版电子书里的隐藏 WebView 与模块下载弹窗、界面上的模块说明都不再保留）
- 公版电子书页打开白屏几秒的问题随之消失：元凶就是 0.1.89 在页面首帧同步创建的隐藏 WebView（首次创建 WebView 要在主线程初始化内核，官方文档也点名这一点）
- 插件注入从只接 FullWebScreen 抽成公共 PluginHook，导航里点开站点的浏览页（WebViewActivity）也接上：装了 @match 命中的插件后，在导航里打开的站点也会生效
- 插件页说明更新：插件在 App 内打开的网页都生效

学通导航 0.1.89 更新内容

- 插件商店改成接平台：GreasyFork（公开 JSON 接口）、ScriptCat 脚本猫、Userscript.Zone，不再只有自带示例
- 商店页可按关键词搜、按网站域名查（GreasyFork by-site），可切换排序（安装量 / 评分 / 最近更新），每条显示安装量、评分、更新时间
- GreasyFork 地址可在 源 里改成镜像（默认官方 zh-CN 站）；国内直连不通时换镜像即可；自建清单源保留
- 新增模块式插件：脚本里写 window.NAVPLUGIN = { name, search(q), detail(url) } 即可当数据源，公版电子书搜索时会把它的结果一并列出；点下载列出下载候选，选中后经 GM_download 落盘（带站点登录态）
- 新增 JVM 单测：GreasyFork JSON 解析、ScriptCat 搜索页与详情页解析、Userscript.Zone 解析、安装量格式化

学通导航 0.1.87 更新内容

- 账号页新增 JS 插件（像装扩展一样）：内置一个商店源（清单 JSON），可安装 / 卸载 / 更新；也可自己加源，或从本机导入 .js、粘贴脚本
- 插件格式与油猴脚本一致（==UserScript== 元数据块：@name / @match / @include / @exclude / @grant / @run-at），按站点匹配后注入内置浏览器页面
- 插件运行时（GM 桥）：GM_getValue / GM_setValue / GM_deleteValue / GM_listValues、GM_xmlhttpRequest（自动带上该站已保存的登录 Cookie，不受页面 CORS 限制）、GM_download（走 App 下载保存通道）、GM_addStyle、GM_log；插件日志在插件页可看
- 站点登录页照云盘账号那套重做：只填一个网址，进入即弹登录教程，顶栏只有 返回 / 手动输入 Cookie / 保存；登录成功后轮询 Cookie 自动检测并保存
- 删除 0.1.83 的探测书源与自定义书源（账号页与公版电子书里都不再有书源入口），不再内置任何站点规则
- 新增 JVM 单测：元数据解析、match 通配/排除/正则、id 生成、origin 规则、商店清单解析与地址拼接、sha256

学通导航 0.1.83 更新内容

- 自建站点登录简化成只填一个网址：不再填名称、登录页（名称自动用域名），首次进入弹一次「登录教程」
- 照云盘账号那套补齐：页面登录完返回自动保存登录态（换过域名也读得到），读不到可点「粘贴Cookie」从剪贴板贴整段 cookie
- 新增「探测书源」：点开后在站内搜一次书、点左上角 ← 返回，输入刚才搜的关键词，自动从网页发出的请求里找出搜索接口（GET/POST、地址、列表路径、标题/作者/链接字段）
- 探测结果先弹预览（接口地址、字段、前 5 条书名），确认后一键保存成自定义书源，并自动关联这个站点（搜书时强制带它的登录态）
- 自定义书源解析补上「响应根就是 JSON 数组」的情况（探测会给出 __root[] 路径）
- 新增纯函数单测 9 条：GET/POST 关键词识别、嵌套列表路径、根数组、字段挑选、关键词替换、书源关联、根数组解析，随 CI 跑
- 说明：探测靠网页自己发出的请求，若该站的搜索由前端加密或关键词不进请求，会提示手动去「书源」里填；App 不预置任何站点域名和规则
