# 简改（JianGai）v1.2.0

比 GameGuardian 更简单的游戏数值抓取与修改器。给已经取得 root 的 Android 手机用。

## 三步

1. **选游戏**：点「① 选游戏」，从正在运行的用户进程里点游戏包名。
2. **抓数值**：在游戏里找到看得到的数字（金币、血量、钻石），回简改按数字键填上，选对类型（默认整数），点「① 抓取这个值」。
3. **缩小 / 修改**：回游戏把数值改掉，回简改填上新数值，点「② 缩小范围」。命中少时会自动打开结果页；点一行进去「写入」新值，或「锁定这一条」让值不再变。

不想重填新值，也可以用「变大 / 变小 / 变了 / 没变」按变化直接缩。

## 功能（v1.2.0）

- **进程列表修复**：`ps -A` 每行 9 列，v1.1 按 10 列判断把所有行滤掉了；v1.2.0 改为 8 列下限并加无 root 的回退读取（先 `su ps -A`，读不到再 `/system/bin/sh ps -A`）。
- **6 种数值**：整数（4 字节）、浮点（4 字节）、整64、浮64、字节、短整
- **首扫条件**：等于 / 不等于 / 大于 / 小于，点条件按钮循环切换
- **变化筛选**：变大 / 变小 / 变了 / 没变，不用重新输入数值
- **写入 & 锁定**：单条写入、单条锁定/解除；结果页可「锁定本页」「解除本页」
- **自动打开结果**：命中 ≤ 12 时直接跳到结果页
- **悬浮窗权限入口**：主界面「开启悬浮窗权限」，跳到系统「显示在其他应用上层」页面；manifest 已声明 `android.permission.SYSTEM_ALERT_WINDOW`
- **root 内存引擎**：静态 aarch64 ELF 内嵌在 APK，首次抓取值时释放到 `/data/local/tmp/jian_gai_memtol`

## 权限

- 需要 root（超级用户管理里给「简改」授权）。
- 悬浮窗权限在系统设置里打开后生效；当前版本先做权限入口，游戏内浮窗面板留待后续版本。
- 只扫描所选游戏进程的 `/proc/<pid>/mem` 可读区域，不改动别的进程。
- 锁定由后台 `hold` 子进程每 0.4 秒写回目标地址；退出简改或换游戏时自动结束。

## 源码

- `app/src/main/java/com/jingluo/jiangai/MainActivity.java`：界面与流程
- `app/src/main/java/com/jingluo/jiangai/MemPayload.java`：内嵌的引擎载荷（base64）
- `engine/memory_tool.c`：root 内存引擎源码（静态 ELF）
- `engine/build_engine.sh`：编译引擎
- `app/src/main/res/`：布局与字符串
- `.github/workflows/android-build.yml`：GitHub Actions 云编译

## 云构建

推到 `main` 后由 GitHub Actions `ubuntu-latest` 构建 Debug APK，产物名 `jiangai-debug`。
