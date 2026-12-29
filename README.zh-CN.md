<div align="center">

<img src="docs/images/hero.png" alt="bb10-t3-pocket 横幅" width="100%" />

# bb10-t3-pocket

**面向黑莓 Classic（BB10 / Android 4.3）方屏与实体键盘的非官方 [T3 Code](https://github.com/pingdotgg/t3code) 客户端。**

[![Version](https://img.shields.io/badge/version-v0.1.0-68e2bc?style=flat-square&labelColor=1b2123)](https://github.com/DracoYan-111/bb10-t3-pocket/releases)
[![Min SDK](https://img.shields.io/badge/Android-4.3%20(API%2018)-3ddc84?style=flat-square&labelColor=1b2123)](#源码构建)
[![License](https://img.shields.io/badge/license-MIT-blue?style=flat-square&labelColor=1b2123)](LICENSE)
[![Language](https://img.shields.io/badge/i18n-English%20%7C%20%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-ffc275?style=flat-square&labelColor=1b2123)](README.md)

[English](README.md) · **简体中文**

</div>

---

## 项目简介

`bb10-t3-pocket` 让你在 **BlackBerry Classic (Q20)** 上直接查看、回复和新建电脑端 **T3 Code** 的 AI 编码会话——无论是在家连接同一 Wi-Fi，还是出门通过 4G 经 T3 Connect 公网隧道连接。模型、开发工具和代码仓库都留在你的电脑上，手机端无需配置任何模型 API Key。

- **专为 720×720 方屏与实体键盘打造**：完整适配光学触控板、方向键和 QWERTY 全键盘快捷键（`P`、`N`、`L`、`I`、`T`、`B`、`R`、`X`、空格翻页）。
- **公网长会话极速同步**：优先走 **gzip 压缩 HTTP 窗口接口**（`/api/orchestration/threads/:id/bounded`，体积缩小约 12 倍）配合流式 `JsonReader` 边下边解析，再通过 WebSocket `afterSequence` 增量接续实时消息流（仅 67 字节握手），彻底解决旧版 Android 4.3 无 WebSocket 压缩导致的公网超时。
- **原生 Markdown 渲染（API 18）**：零外部依赖的 `Spannable` 渲染器，支持标题、加粗/斜体/删除线、行内代码标签、带语言标识的围栏代码块、表格、任务复选框、引用竖线和链接高亮。
- **应用内实时中英文切换**：支持 **跟随系统 / 简体中文 / English**，可在配对页右上角、设置菜单或列表页按 **`L`** 键实时切换，无需重启应用或断线重连。
- **极致轻量化**：纯 Java 8 + OkHttp 3.12.13（内置 Android 4.3 TLS 1.2 适配），无 Gradle/重型 UI 框架，安装包仅约 240 KB。

---

## 界面预览

<p align="center">
  <img src="docs/images/screenshots.png" alt="bb10-t3-pocket 界面预览：英文列表、原生 Markdown 渲染与中文列表" width="100%" />
</p>

---

## 架构与同步机制

<p align="center">
  <img src="docs/images/architecture.png" alt="bb10-t3-pocket 架构与 gzip 增量同步流程" width="100%" />
</p>

1. **首屏流式加载**：打开会话时，`Connection.fetchBounded()` 发起带 gzip 压缩的 `GET /api/orchestration/threads/:id/bounded` 请求；`FrameReader.parseBounded()` 直接从响应流跳过庞大的工具执行记录（`nodes`、`visibleTurnItems`、检查点），大幅降低黑莓 10 Dalvik 堆内存峰值。
2. **实时增量接续**：拿到 `snapshotSequence` 和 `eventLogId` 后，`Session` 立即调用 `orchestration.subscribeThread`（携带 `afterSequence` + `requestCompletionMarker: true`），服务端仅返回 67 字节的 `synchronized` 即可进入实时 `message.updated` 事件流。
3. **自动兼容回退**：若服务端暂不支持 `/bounded` 接口，自动平滑回退到 WebSocket `getThreadProjection` + `subscribeThread` 模式。

---

## 快速开始

### 1. 在黑莓上安装 APK

从 [Releases](https://github.com/DracoYan-111/bb10-t3-pocket/releases) 下载 `bb10-t3-pocket-0.1.0.apk`（或自行源码编译），传到黑莓手机的 `Downloads` 文件夹，在文件管理器中直接点击安装即可。

### 2. 在 Mac 上生成一次性配对码

保持电脑唤醒并运行 **T3 Code**，在 Finder 中双击 `Pair.command`（或在终端运行）：

```bash
./Pair.command              # 自动跟随系统语言（中/英）
./Pair.command --lang zh    # 指定中文输出
./Pair.command --check      # 仅检查可用地址，不生成配对码
```

脚本会自动核验本机 **T3 Connect 公网 HTTPS 隧道地址**（适合 4G / 异地 Wi-Fi）和 **局域网地址**（适合可信 Wi-Fi），确认环境标识一致后生成 5 分钟有效的一次性配对码（仅申请 `orchestration:read` 与 `orchestration:operate` 权限）。

### 3. 完成配对

1. 在黑莓打开 **T3 Pocket**；
2. 填入 **公网 HTTPS 地址** 或 **局域网 `IP:端口`**，再填入一次性配对码；
   - 也支持直接将电脑端生成的完整配对链接（`https://.../pair#token=...`）粘贴到地址栏，配对码留空。
3. 点击 **连接电脑**。首页将汇总当前环境下所有项目的会话，按普通会话、**工作中**（默认展开）与 **已搞定**（默认折叠）分组展示。

---

## 键盘与触控板快捷键

| 位置 | 操作说明 |
| --- | --- |
| **会话列表** | 光学触控板上/下移动 · 中键或回车打开 · 向左或返回键退一级 |
| **项目筛选** | 点击顶部「所有项目」或按 `P` 切换项目 |
| **分组开合** | 「工作中」默认展开，「已搞定」默认收起；点击标题或选中后按中键即可原页展开/收起 |
| **历史会话** | 按 `B` 跳到底部「已搞定」，按中键展开；点击「加载更多」分页加载更早历史 |
| **新建会话** | 按 `N` 或点 `+`（默认使用项目模型，缺省取该项目最近会话模型） |
| **语言切换** | 列表页按 `L`、配对页点右上角 `EN`/`中文`，或进入「连接设置 → 语言」实时切换 |
| **阅读消息** | `I` 或中键进入回复 · `T` 跳到开头 · `B` 跳到末尾 · `空格` 向下翻页 · `Shift + 空格` 向上翻页 |
| **输入回复** | `Enter` 发送 · `Shift + Enter` 换行 · 返回键退出输入 |
| **同步与停止** | `R` 重新连接或重试同步 · `X`（或右上角方形按钮）确认后停止当前运行任务 |

---

## 源码构建

需要 **JDK 17**、Android SDK **`platforms;android-18`** 与 **`build-tools;35.0.0`**（可通过 `JAVA_HOME`、`ANDROID_HOME`、`BUILD_TOOLS` 覆盖默认路径）。

```bash
# 运行协议、多语言、Markdown 与状态机单元测试
./test/check.sh

# 编译并签名生成 dist/bb10-t3-pocket-0.1.0.apk（API 18，v1 + v2 签名）
./build.sh
```

### 本地模拟服务端（开发测试）

```bash
bun test/fixture.mjs
```

启动仅监听本机回环地址 `46984` 端口的模拟 T3 v2 服务。Android 模拟器填入 `10.0.2.2:46984`、配对码 `demo` 即可本地调试。

---

## 网络安全与隐私

- **明文 HTTP 限制**：仅允许私有局域网 IPv4 / 回环地址使用明文 HTTP，连接前会弹窗确认；公网地址强制要求 HTTPS 并校验系统证书。
- **无云端账号依赖**：公网访问复用本机已开启的 T3 Connect 隧道，通过受限范围的一次性配对码换取访问令牌。
- **令牌管理与撤销**：登录令牌保存在应用私有 `SharedPreferences` 中，重新配对会自动清除；如手机遗失，可在电脑端 T3 Code 客户端管理中随时撤销 `T3 Pocket`。
- **不落盘聊天记录**：会话消息仅保存在内存中，退出即释放，不写入本地文件。

---

## 目录结构

```text
bb10-t3-pocket/
├── AndroidManifest.xml
├── Pair.command                  # macOS 双语配对与地址检查脚本
├── build.sh                      # 无 Gradle 纯命令行编译打包脚本
├── docs/images/                  # README 横幅、截图与架构图
├── res/drawable-xhdpi/           # Lucide 界面图标
├── src/top/dracoyan/t3pocket/
│   ├── PocketActivity.java       # 主界面、快捷键/触控板导航与语言切换
│   ├── Session.java              # 连接生命周期、gzip 窗口读取与 WS 增量接续
│   ├── Connection.java           # OkHttp 3.12 网络层、TLS 1.2 与 /bounded 请求
│   ├── FrameReader.java          # 流式 JsonReader，自动跳过工具大字段
│   ├── Markdown.java             # 原生 API 18 Markdown-to-Spannable 渲染器
│   ├── I18n.java                 # 实时中英文多语言切换
│   ├── Inbox.java                # 项目、会话与已搞定历史分页状态
│   ├── Feed.java                 # 原页分组与键盘光标排序
│   ├── ThreadRows.java           # 方屏自定义列表适配器
│   ├── Ui.java                   # 公共控件与对话正文渲染
│   ├── Wire.java                 # 协议 v2 请求构造与配对链接解析
│   └── Tls12.java                # Android 4.3 TLS 1.2 兼容封装
└── test/
    ├── Checks.java               # 纯 JVM 单元测试（多语言、Markdown、协议、状态）
    ├── check.sh
    └── fixture.mjs               # 本地模拟 T3 v2 服务
```

---

## 开源许可

`bb10-t3-pocket` 基于 [MIT License](LICENSE) 开源。

第三方依赖许可：
- **OkHttp 3.12.13** & **Okio 1.15.0** — Apache License 2.0（[LICENSE-Apache-2.0.txt](LICENSE-Apache-2.0.txt)）
- **Lucide Icons 0.468.0** — ISC License（[LICENSE-lucide](LICENSE-lucide)）
