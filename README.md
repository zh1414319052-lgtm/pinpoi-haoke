# 兴趣地点图钉管理 / PinPoi（浩科优化版）

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

> **正式发布与下载入口 / Official Haoke Download Page**  
> 本仓库为 **兴趣地点图钉管理 / PinPoi（浩科优化版）** 依据 **GPL-3.0-only** 协议公开的完整对应源代码。正式版安装包与版本说明请前往浩科工具站软件详情页获取：  
> **https://www.haoke.org/software/27b8f1dc3380aa19**

---

## 简介 / Overview

**兴趣地点图钉管理（PinPoi 浩科优化版）** 是一款离线优先、纯净无广告、无遥测的 Android 本地兴趣点（POI）收藏、检索与外部导航联动工具。支持离线导入 **GPX、KML、KMZ、GeoJSON、OV2、GeoRSS、ASC、CSV** 及 ZIP 压缩集合，并按坐标半径或全局关键词快速筛选，一键唤起高德、百度、腾讯等导航应用。

**PinPoi (Haoke Edition)** is an offline-first, ad-free, telemetry-free Android Point-of-Interest (POI) manager and navigator launcher built upon upstream PinPoi. It imports **GPX, KML, KMZ, GeoJSON, OV2, GeoRSS, ASC, CSV**, and ZIP archives into local collections, supports map-first browsing, radius/global search, and hands off destinations with automatic coordinate alignment.

---

## 当前正式版亮点 / What's New in `1.11.3-haoke.3`

- **风格 B 沉浸式地图抽屉首页与全新图标 / Style B Map-First Sheet UI & Adaptive Icon**：
  - 上半屏沉浸式实时交互地图（半透明搜索半径蓝圈、发光蓝点中心、按集合着色的水滴图钉与星标收藏图钉、顶部悬浮搜索胶囊与快捷工具栏、单枚右下角 GPS 定位按钮）；
  - 下半屏 24dp 顶圆角纯白控制抽屉（暖金「★ 收藏」入口、坐标编辑条、4 枚筛选胶囊、关键词实时过滤与深海蓝主按钮）；
  - 统一所有子页面白底细线顶栏与 16dp 卡片体系，适配浅色/深色主题与 Android 10–17 Edge-to-Edge 安全区；
  - 配套设计等高线蓝钉金星自适应应用图标。
- **7 项核心功能增强 / 7 Core Enhancements**：
  1. **手动增删改兴趣点 + 地图长按落钉**：无需外部文件即可直接创建/编辑/删除地点，或在首页/全屏地图长按设为搜索中心或新增地点。
  2. **国内坐标系离线纠偏 + 国内导航联动**：内置离线 WGS-84 ↔ GCJ-02 ↔ BD-09 互转，高德底图自动对齐，一键选择高德地图、百度地图、腾讯地图或标准 WGS-84/GCJ-02 通用导航。
  3. **多格式导出与分享**：支持将任意集合或全部收藏导出为 **GPX 1.1 / KML 2.2 / 带 UTF-8 BOM 的 CSV** 并通过系统分享或 SAF 本地保存。
  4. **不限距离全局检索 + 全部收藏直达**：支持按名称与个人备注跨距离检索，首页暖金胶囊一键打开全部收藏。
  5. **导入前预览 + 覆盖/追加去重**：导入前预览识别格式、总点数与前 3 条示例，并可选择覆盖原集合或按坐标去重追加。
  6. **粘贴文本批量导入**：直接粘贴多行微信/网页坐标文本，自动解析多种中英文分隔符并批量入库。
  7. **自定义集合图钉配色**：12 色方案与自动配色，同步展示于集合列表、附近列表与地图图钉。
- **中英文双语与基础缺陷修复 / Bilingual Support & Fixes**：
  - 严格遵循系统首选语言（index 0）在简体中文与英文间自动切换；
  - 修复上游 RSS 导入路由、GeoJSON/ZIP 魔数与内容嗅探、UTF-8 BOM 与异常 XML 容错、SQLite 备份两阶段校验、GPS 精度比较逻辑反转等缺陷，并移除闭源 AdMob 广告依赖；
  - 接入浩科 Android v2 Ed25519 签名只读更新通知（前台静默防抖检查 + 手动检查，仅跳转浩科官网版本页）。

---

## 运行环境与正式包校验 / Requirements & Release Verification

| 项目 / Item | 信息 / Value |
| --- | --- |
| 当前版本 / Version | `1.11.3-haoke.3` (`versionCode: 99`) |
| 应用包名 / Application ID | `io.github.fvasco.pinpoi` |
| 系统要求 / Min OS | Android 10+ (API 29) · Target SDK 35 |
| 安装包体积 / APK Size | `4,482,286` bytes (~4.27 MB, R8 minified) |
| 安装包 SHA-256 / APK SHA-256 | `53946263567a24bfbb09cea44a4bc014818ea036ffd9012db671de5b0efbcc6a` |
| 正式版签名证书 SHA-256 | `8164c43588816f9e161df4d75d43f2a35fa4626799dc4e89558234513240decd` |
| 浩科官网下载页 / Download Page | https://www.haoke.org/software/27b8f1dc3380aa19 |

### 验证记录 / Verification Summary

- **单元测试 / Unit Tests**：Debug 与 Release 共 20 项 JUnit 测试全部通过（`PrimaryLanguageHelperTest`、`PinPoiFeaturesUnitTest`、`HaokeUpdateTest` Ed25519 签名/防回滚/证书绑定/节流/忽略策略）。
- **真机实测 / Physical Device Testing**：在 Android 17 真机（`PKG110`, 1080×2376, `zh-CN`）完成冷启动、高德底图与 50 公里蓝圈渲染、批量粘贴 5 条北京地标导入预览与落库、首页彩色与星标图钉展示、列表/全屏地图切换、逆地理编码与收藏切换、高德/百度/腾讯导航选择器及浩科线上 Ed25519 更新通道实时验签，0 崩溃。

---

## 从源码构建 / Building from Source

需要 JDK 17/21、Android SDK（API 35）与 Gradle 8.11+：

```bash
gradle :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleRelease
```

正式版签名通过环境变量注入（仓库内不包含任何密钥或密码）：`PINPOI_KEYSTORE_PATH`、`PINPOI_KEYSTORE_ALIAS`、`PINPOI_STORE_PASS`、`PINPOI_KEY_PASS`。

---

## 上游归属与开源协议 / Upstream Attribution & License

- **上游项目 / Upstream Project**：[fvasco/pinpoi](https://github.com/fvasco/pinpoi)（基于上游版本 `1.11.3`，提交 `5c8791bcec9da3429d71dc52c0503108ba9d6ab8`）
- **原作者 / Original Author**：Francesco Vasco
- **开源许可证 / License**：GNU General Public License v3.0 only（`GPL-3.0-only`），完整协议文本见 [LICENSE](LICENSE)。
