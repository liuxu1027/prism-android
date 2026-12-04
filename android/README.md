# Prism Download Manager — Android (Kotlin Jetpack Compose + Rust UniFFI)

本工程实现了 **Kotlin 原生界面与安卓系统服务 + 复用原版 `prism-core` / `prism-torrent` Rust 内核**。

`rust/prism-ffi/src/lib.rs` 已按原仓库 `crates/prism-core` 的真实公开接口重写
（入口是 `manager::Core::start(CoreOptions { data_dir, ipc, clipboard })`，
启动拿一次 `bootstrap()`，之后靠 `subscribe()` 的事件流驱动；
`CoreConfig`、`PrismCore::initialize`、`NewDownloadRequest` 这些名字在原仓库里
不存在，不要再按脚手架初版的写法去对）。只有当上游改了 API 签名时，
才需要对照 `upstream/crates/prism-core` 再调整。

## 目录结构

- `rust/prism-ffi/`: UniFFI 跨语言桥接 crate，把 `prism-core` 与 `prism-torrent` 暴露为安卓 `libprism_ffi.so` 及 Kotlin 绑定。
- `android/`: 原生 Android Studio（Gradle Kotlin DSL + Jetpack Compose Material 3 + ForegroundService）工程。
- `.github/workflows/build-android-apk.yml`: GitHub Actions 云端自动构建 APK 工作流。
- `upstream/`: 原仓库克隆（CI 里自动 clone，本地手动 clone；不要提交进本仓库）。

## 方式一：GitHub Actions 云端自动打包（推荐）

1. 将全部目录（含 `.github/`、`android/`、`rust/`）推送到你的 GitHub 仓库 `main` 分支（`upstream/` 不要提交，工作流自己 clone）。
2. 打开仓库的 **Actions** 标签页，运行 **Build Prism Android APK** 工作流。
3. 构建完成后，在工作流页面的 **Artifacts** 区域下载 `prism-android-debug-apk` 并安装到安卓手机。

> 注意：工作流每次都拉取上游最新提交（`git clone --depth 1`）。如果上游改了 API 签名，
> 构建会在 Rust 编译那一步失败，这时再对照 `upstream/crates/prism-core` 调整
> `rust/prism-ffi/src/lib.rs`。

## 方式二：本地交叉编译与 Android Studio 打包

1. 克隆原仓库到项目根目录的 `upstream/`：
   ```bash
   git clone https://github.com/FortoGraphy/prism-download-manager.git upstream
   ```

2. 安装安卓交叉编译工具链：
   ```bash
   rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
   cargo install cargo-ndk
   ```
   工具链需要 rustc ≥ 1.95（传递依赖 parking_lot 0.13、zip 9.9 等要求的新版）。

3. 生成 `.so` 与 Kotlin 绑定：
   ```bash
   cd rust/prism-ffi
   chmod +x build-android.sh
   ./build-android.sh
   ```

4. 使用 Android Studio 打开 `android/`：
   - 同步 Gradle 后直接点击 **Run** 真机调试，或执行 `./gradlew assembleRelease` 生成 APK。
