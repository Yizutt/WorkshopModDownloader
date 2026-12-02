# 工坊下载器（WorkshopModDownloader）

Android 上的 **Steam 创意工坊浏览 + 下载** 工具，**全程匿名，不登录任何 Steam 账号**。

## 功能

- 浏览任意游戏的工坊：填 AppID → 排序 / 标签 / 关键词 / 多页
- 一键下载模组，**自动分流两条下载路径**：
  | 路径 | 适用 | 机制 | 匿名 |
  |---|---|---|---|
  | **UGC 直链** | 缺氧等「单文件」工坊 | 一个模组 = 一个 zip 的公开直链（Web API 的 `file_url`） | ✅ 免登录、免 CM、免 entitlement |
  | **SteamPipe** | CS2 / TF2 / Dota2 等 depot 型工坊 | CM 匿名登录 → PICS `depots.workshopdepot` → depot key → 请求码 → manifest → 分块解密 | F2P 游戏 ✅ |
- 下载进度 / 日志 / 完成文件清单；文件落在 app 专属外部目录 `Android/data/top.apricityx.wsd/files/Download/workshop/`

## 工程结构

```
app/            Android UI（单 Activity，纯代码构建视图，无 XML layout）
steam-protocol/ Steam CM 协议实现（protobuf over OkHttp WebSocket，含匿名登录与 UM 服务调用）
workshop-core/  下载内核（解析器 / 直链下载 / SteamPipe 下载 / 分块解密 / 校验）
```

`steam-protocol` 与 `workshop-core` 来自 `Apricityx/WorkshopAndroidDownloader`（作者本人），本工程在其基础上：

- 修复 `hcontent_file` uint64 溢出（见下）
- 新增一个精简的独立 app 模块 + GitHub Actions 出包

## 关键修复：`hcontent_file` uint64 溢出

Steam Web API 把 uint64 字段以**带引号的十进制字符串**返回，且可能超过 Kotlin `Long` 上限：

```json
"hcontent_file": "14879597377134768462"   // > Long.MAX (9223372036854775807)
```

原 DTO 用 `Long?` 接收 → kotlinx 按数字解析 → 抛
`Unexpected JSON token ... Numeric value overflow at path: $.response.publishedfiledetails[0].hcontent_file`
→ **整个 resolve() 失败**，哪怕这条目其实带着可用的 `file_url`（缺氧模组正是这种单文件 UGC 条目）。

修法：`workshop-core/.../UnsignedIds.kt` 提供 `ULongFromStringOrNumberSerializer`（quoted / unquoted 都吃），
DTO 改为 `ULong`。

验证（实测，非推断）：打补丁前逐字复现上述报错；打补丁后同一条目正确解析为
`DirectUrlItem(fileUrl=https://cdn.steamusercontent.com/ugc/...)`，CS2 条目正确解析为
`UgcManifestItem(manifestId=5442034201075325018, depotId=730)`。

## 云端构建 APK（GitHub Actions）

仓库已带 `.github/workflows/build-apk.yml`：

1. 把本目录推到一个 GitHub 仓库（新建空仓库即可）
2. Actions → **Build APK** → Run workflow（或 push 到 main / 打 v* tag 自动触发）
3. 完成后在 **Artifacts** 下载 `workshop-mod-downloader-apk`（里面是 APK）

APK 产物路径：`app/build/outputs/apk/release/*.apk`

签名：默认用 debug 签名（可直接安装）。若在仓库 **Settings → Secrets** 里配置
`RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`，
CI 会自动改用正式签名。

## 本地构建

```bash
# 需要 JDK 21 + Android SDK (compileSdk 35)
./gradlew :app:assembleRelease
./gradlew :workshop-core:test
```

## 依赖要点

- `com.github.luben:zstd-jni:1.5.6-9@aar` —— **必须用 `@aar` 变体**：
  只有它带 `jni/arm64-v8a/libzstd-jni-*.so`；桌面 `.jar` 没有 Android 原生库。
  现代 depot（CS2 等）的分块是 Zstd 容器。
- `org.tukaani:xz` —— 老格式 VZip(LZMA) 分块。
- `org.jetbrains.kotlinx:kotlinx-serialization-json` —— Web API JSON（注意 uint64 字段是字符串）。

## 协议备忘（踩坑记录）

- **CM 节点探活**：部分节点 TCP 连得上却不发握手包，连过去就是死等，必须先探测。
- **CDN token 必须走 UM 服务** `ContentServerDirectory.GetCDNAuthToken#1`；
  裸 EMsg `ClientGetCDNAuthToken(5546)` 已被 Valve 废弃，服务端静默丢弃（无响应）。
- **manifest 路径**：`/depot/<depotid>/manifest/<gid>/5/<requestCode>`（少 requestCode → 401）。
- **CDN 节点**：会话 cell 由出口 IP 决定（国内出口 → 中国节点）。
  中国节点 `dl.steam.clngaa.com` / `st.dl.eccdnx.com` / `xz.pphimalayanrt.com` 对匿名内容一律 403/401，
  且需要 query token；**改用全球 SteamCache 节点**（`cacheN-<region>.steamcontent.com`）就不需要 token。
- **分块解密**：AES-256-CBC，IV = `AES-ECB(密文前 16 字节)`（**不是零 IV**）。
  解密后三种容器：`VSZa`(Zstd) / `VZa`(VZip/LZMA) / `PK`(Zip)。
  现代容器**不是 PKCS7 padding**，不要剥 padding（剥了会少 8 字节）。
- **买断制游戏**（如缺氧本体）的 depot 型内容需要 entitlement，匿名拿不到 manifest 请求码；
  但缺氧的工坊模组走 UGC 直链，**匿名可下**。
