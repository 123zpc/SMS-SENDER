# 打包优化建议

> 只给方案，未改 `.github/workflows/android-build.yml`。现状：workflow 只打 debug 包，固定改名为 `SMS-SENDER.apk` 上传；推 `v*` 标签时由 softprops/action-gh-release@v2 创建 Release，说明为 GitHub 自动生成的 changelog。

1. **APK 文件名带上版本号**：构建后按 `SMS-SENDER-${{ github.ref_name }}.apk` 命名再上传，下载后不用打开包也能区分版本，多个版本放一起不会互相覆盖。
2. **Release 附带 SHA-256 校验文件**：构建后生成 `SMS-SENDER.apk.sha256` 一并上传，方便用户核对下载是否完整、是否被篡改。
3. **Release 说明加固定模板**：在 release 步骤用固定模板写清版本号、主要变化和最低系统要求（Android 8.0+），比现在纯自动生成的提交列表对用户更有用。
4. **增加 release 构建并签名**：现在正式版发的也是 debug 包，改成 `assembleRelease` + 签名配置后，正式包体积更小、无调试信息，才适合作为 Release 分发。
5. **`action-gh-release` 从 v2 升到 v3**：v2 已停止维护且跑在 GitHub 废弃的 Node 20 上，升 v3 后 workflow 不会再报 Node 20 废弃警告。
