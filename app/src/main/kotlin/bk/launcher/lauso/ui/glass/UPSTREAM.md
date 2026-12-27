# 开关控件来源与本地适配

`GlassSwitchControl.kt` 的尺寸、绘制、颜色、悬停、按压、弹簧、点击语义和触觉来自
`compose-miuix-ui/miuix` 的 `v0.9.4`，固定提交
`39c40f99844227b853f0049a0933b1f3ae6c00ba`：

- [原 Switch.kt](https://github.com/compose-miuix-ui/miuix/blob/39c40f99844227b853f0049a0933b1f3ae6c00ba/miuix-ui/src/commonMain/kotlin/top/yukonga/miuix/kmp/basic/Switch.kt)。
- 原版权和 SPDX 标记保留，Apache-2.0 完整许可见 [LICENSE-MIUIX](LICENSE-MIUIX)。

本地接管开关的拖动结束、取消及位移单位转换。实际解析的 Compose Foundation 1.12.0 中，
`draggable` 在取消时也调用 `onDragStopped`，速度为零；原 Switch 在这个回调里仅判断
位移是否过半，因此 ACTION_CANCEL 也能触发配置保存。459 APK 的定向设备输入已复现。
以 `detectHorizontalDragGestures` 的独立结束／取消回调修正，不通过速度是否为零猜测结果。

成功松手可以提交一次切换；取消、失焦、checked/enabled、density/布局方向变化和拆卸仅清除位移和交互。
原 toggleable 继续负责点击、键盘及无障碍操作。玻璃材质仍由 GlassControls 的同一入口提供，
49×28dp 轨道、20dp 滑块、原弹簧和拖动阻尼不变。

指针输入是物理px，滑块偏移和阈值是dp；本地先除以当前density，再转换RTL逻辑方向，
保留原1/2阻尼、21dp行程和10.5dp提交阈值。`test-switch-drag-host.mjs`直接编译单位转换
并提取真实拖动/释放回调，覆盖多density、LTR/RTL、阈值和取消；它不模拟实际触屏分发。

上游 SwitchColors 的颜色选择方法属于依赖模块内部，因此本地同时保留相同的
八色值数据类 GlassSwitchColors；调用方原有八项颜色表达式保持不变。

此适配不修改依赖 JAR，不替换其他 Miuix 控件，不创建持久设置或第二条配置通道。
设备复现和对应修复验收归属以项目根的 IMPLEMENTATION_STATUS.md 为准。
