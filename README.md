# 简改（JianGai）

比 GameGuardian 更简单的游戏数值抓取与修改器。给已经取得 root 的 Android 手机用。

## 三步

1. **选游戏**：点「① 选游戏」，从正在运行的用户进程里点游戏包名。
2. **抓数值**：在游戏里找到看得到的数字（金币、血量、钻石），回简改按数字键填上，选对类型（默认整数），点「① 抓取这个值」。
3. **缩小 / 修改**：回游戏把数值改掉，回简改填上新数值，点「② 缩小范围」。命中少时会自动打开结果页；点一行进去「写入」新值，或「锁定这一条」让值不再变。

不想重填新值，也可以用「变大 / 变小 / 变了 / 没变」按变化直接缩。

## 数值类型

- `整数`：4 字节有符号整数（多数游戏金币、数量）
- `浮点`：4 字节 float（带小数，如 1.5、20.0）
- `64位整数`：8 字节整数
- `64位浮点`：8 字节 double

## 权限

- 需要 root（超级用户管理里给「简改」授权）。
- 首次抓取值时会自动释放内存引擎到 `/data/local/tmp/jian_gai_memtol`。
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
