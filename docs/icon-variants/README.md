# 应用图标两方案

纸飞机造型统一换成实心填充（去掉原来细线稿 + 右下角三个信号点），
应用内 Logo（关于页）和通知栏小图标都同步成同一造型。

## 方案 A（已应用到代码，默认随 v1.3.3 发布）

白色极简，与新版白色主题一致。

- 桌面图标：纯白底 + 实心品牌蓝（#2563EB）纸飞机，白色折痕线
  - `app/src/main/res/drawable/ic_launcher_background.xml`
  - `app/src/main/res/drawable/ic_launcher_foreground.xml`
- 应用内 Logo：蓝渐变底 + 白色实心纸飞机（与桌面图标反相）
  - 应用内 Logo 已去掉（关于页不再显示 logo），`app_logo.xml` 已删除。桌面图标与通知图标改回直接画的矢量（v1.3.5 的 `ic_plane.xml` 单一来源 + layer-list tint 在小米启动器上不渲染，蓝飞机被丢成白色，图标全白，v1.3.7 已 revert）。
- 通知栏：白色实心纸飞机
  - `app/src/main/res/drawable/ic_stat_sms.xml`

## 方案 B（备选，文件在此目录）

蓝渐变底，接近原来的配色但飞机更扎实。

- 桌面图标：蓝渐变（#2563EB → #4F46E5）底 + 白色实心纸飞机
  - `variant-b/ic_launcher_foreground.xml`
  - `variant-b/ic_launcher_background.xml`
- 应用内 Logo 和通知栏与方案 A 相同，不用换。

## 切换方法

选用 B 时，把本目录两个文件覆盖到 `app/src/main/res/drawable/` 下同名文件，
重新打包即可；其他文件不用动。
