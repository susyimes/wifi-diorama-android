# 上帝视角 · Wi-Fi 空间感知

把家放进手机，转动一座微缩的 3D 沙盘。可以跟随走动的人和猫，也可以画出自己的家，拿着手机走一圈，记录不同位置的 Wi-Fi 信号。

[下载 v0.1.0 测试 APK](https://github.com/susyimes/wifi-diorama-android/releases/download/v0.1.0/WiFi-Diorama-v0.1.0-debug.apk) · [版本说明](https://github.com/susyimes/wifi-diorama-android/releases/tag/v0.1.0) · [真机采样指南](docs/wifi.md)

<p>
  <img src="docs/diorama.png" alt="样板间中移动的两位角色和一只橘猫" width="31%" />
  <img src="docs/editor.png" alt="手绘房间与布置家具" width="31%" />
  <img src="docs/survey.png" alt="自绘户型上的本机信号点和插值色块" width="31%" />
</p>

以上画面来自 Android 16 模拟器。演示里的三个信号点均取自模拟器的同一虚拟热点，用来展示记录与插值。

## 哪些数据来自手机

| 内容 | 来源与边界 |
| --- | --- |
| 样板间 | 四个房间的墙体、地面、家具和路由器模型均由代码生成。两个人和猫按 60 秒的路线循环，波纹是示意动画。 |
| 自绘户型 | 在 11 × 8 方格上手动绘制，支持四个可改名的区域和四类家具。格子表示相对位置与大小。 |
| 信号读数 | 读取系统返回的当前 Wi-Fi 连接强度、频率和链路速率。未连接时不填充示例值。 |
| 信号分布 | 人手点选坐标，手机记录信号。白边圆点为采样值，色块为同一房间内、距测点两格以内的局部插值。 |
| 房间估计 | 通过多个热点的信号组合匹配已标定房间，只估计这台手机在哪个房间。信号差异不够时可拒绝给出估计。 |

当前版本没有接入路由器 CSI、雷达或外部人物跟踪硬件。普通 Android Wi-Fi 扫描无法在这里自动生成户型、识别家具或追踪没有携带设备的人和宠物。

## 体验路径

1. **立体沙盘**。拖动旋转，双指缩放或平移，双击复位。点击人物、猫或底部卡片即可跟随，再点一次退出。可以暂停、拖动时间轴、关闭轨迹或波纹。右下角依次为俯视、复位和全屏。
2. **Wi-Fi 实测**。可直接用样板图。若要记录自己的家，先点「画户型」，画出区域并放置家具。保存变更会清空旧的采样与指纹，需要二次确认。
3. 走到实际位置，在图上点选对应位置，按「记录信号」（自动记录 RSSI、频段与链路速率）。点击信号点总数可以查看最近 160 条读数，右侧箭头撤销最后一次记录。家庭网络或路由器变更后，建议先清空数据。
4. **房间指纹**。开启系统定位并按需授予精确位置权限。在至少两个不同房间分别标定，每次需要至少两个有效热点。再点「识别本机」，或打开「开始漫游」，前台每 35 秒尝试识别。也可点击「AI 标定诊断」分析房间混淆原因与补采建议。
5. **AI 空间感知（可选 · GPT-6.3 Astra）**。点顶部钥匙图标配置 OpenAI API Key（默认仅保存在本次进程内存，支持 Android Keystore AES-256-GCM 加密存储）。支持：
   - **AI 识图建户型 / 自然语言改户型**：在「画户型」内导入户型图或输入文字描述，自动生成可撤销的 11×8 户型、家具、墙体材质与路由器坐标。
   - **AI 采样向导**：分析覆盖盲区与近期信号波动，在 3D 沙盘标出下一个高信息量采样点。
   - **墙体衰减与路由/Mesh 优化**：结合物理传播模型生成全屋墙体衰减热图与候选路由/Mesh 3D 预览，支持一键切换实测/预测对比。
   - **Wi-Fi 空间管家**：多轮空间问答与全屋深度体检，返回可点击的 3D 聚焦/高亮/路由预览动作。
   - **AI 实景生活模拟**：在用户自绘户型与真实信号分布上生成 60 秒循环生活剧情，经确定性门洞寻路无穿墙演绎。

不配置 API Key 时，画户型、3D 沙盘、信号记录、本地插值热图与房间指纹均可完全离线运行。所有 AI 请求均直连官方 `https://api.openai.com/v1/responses`（`store=false`），每次发送前必须通过内容确认弹窗，系统严格过滤 BSSID、SSID、MAC 地址与地理坐标，仅发送相对 11×8 网格、匿名信道统计与 dBm 数值。

## 开发与验证

需要 JDK 17 或 21、Android SDK 36、OpenGL ES 2.0。最低支持 Android 8.0（API 26）。工程使用 Gradle 8.12、Android Gradle Plugin 8.10.1、Kotlin 2.1.20，核心网络与协程依赖为 OkHttp 4.12.0、Kotlinx Coroutines 1.10.2 与 AndroidX Core 1.15.0，单元测试使用 JUnit 4 与 `org.json`。

```sh
./gradlew clean assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.wifidiorama/.MainActivity
```

Windows 使用 `gradlew.bat`。APK 是开发测试包，由构建机器的调试密钥签名，不包含分发密钥。其他机器自行构建的 APK 可能使用不同签名，请先备份需要的本地信息再处理安装冲突。

- `DioramaRenderer`、`Shapes` 和 `Apartment` 负责 OpenGL ES 几何、材质明暗和光照投影。
- `Stage` 与 `Camera` 共享模型投影、房间点击拾取和屏幕标签。人物动画来自 `Motion`、`Residents`。
- `FloorPlan`、`PlanEditor` 与 `PlanGeometry` 负责自绘户型、家具摆放和三维模型。
- `Readings` 负责信号采样图，`radio/` 负责系统扫描、散列、存储和房间匹配。

v0.1.0 通过 18 项 JVM 测试和 Android Lint。已在 API 36 模拟器验证沙盘操作、横竖屏、编辑与重载、信号记录、权限请求、Wi-Fi 断开及单热点拒判。真实房间定位的精度、漫游表现和不同厂商的扫描策略仍需真机验证。
